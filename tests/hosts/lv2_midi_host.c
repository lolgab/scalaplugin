// A minimal LV2 host for tests: loads a plugin binary, maps URIDs, sends a note on/off through the
// atom input and reports the output's peak level, from 4 threads at once (each with its own instance).
//
//   cc lv2_midi_host.c -o lv2_midi_host -ldl -lpthread
//   ./lv2_midi_host <plugin binary> <audio outputs> <events port index> <latency port index>
//
// Exits non-zero if an instance stays silent after the note on, or makes sound after the release.

#include <dlfcn.h>
#include <math.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct { const char *URI; void *data; } LV2_Feature;
typedef struct {
    const char *URI;
    void *(*instantiate)(const void *, double, const char *, const LV2_Feature *const *);
    void (*connect_port)(void *, uint32_t, void *);
    void (*activate)(void *);
    void (*run)(void *, uint32_t);
    void (*deactivate)(void *);
    void (*cleanup)(void *);
    const void *(*extension_data)(const char *);
} LV2_Descriptor;
typedef struct { void *handle; uint32_t (*map)(void *, const char *); } LV2_URID_Map;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static const char *uris[256];
static uint32_t nuris;
static uint32_t map(void *h, const char *uri) {
    (void)h;
    pthread_mutex_lock(&lock);
    for (uint32_t i = 0; i < nuris; i++)
        if (!strcmp(uris[i], uri)) { pthread_mutex_unlock(&lock); return i + 1; }
    uris[nuris] = strdup(uri);
    uint32_t r = ++nuris;
    pthread_mutex_unlock(&lock);
    return r;
}

static const LV2_Descriptor *desc;
static int outs, eventsPort, latencyPort, failures;
#define BLOCK 256
#define PORTS 64

// an atom sequence with one 3-byte MIDI event at frame 0
static void midi(uint8_t *buf, uint32_t seqType, uint32_t midiType, uint8_t status, uint8_t key, uint8_t vel) {
    memset(buf, 0, 64);
    uint32_t *w = (uint32_t *)buf;
    w[0] = 8 + 16 + 8; w[1] = seqType; // atom: size (body), type
    w[2] = 0; w[3] = 0;                // sequence body: unit, pad
    int64_t *frames = (int64_t *)(buf + 16); *frames = 0;
    uint32_t *ev = (uint32_t *)(buf + 24); ev[0] = 3; ev[1] = midiType;
    buf[32] = status; buf[33] = key; buf[34] = vel;
}

static void *worker(void *arg) {
    long id = (long)arg;
    LV2_URID_Map m = {NULL, map};
    LV2_Feature f = {"http://lv2plug.in/ns/ext/urid#map", &m};
    const LV2_Feature *features[] = {&f, NULL};
    void *inst = desc->instantiate(desc, 48000, "", features);
    if (!inst) { printf("instance %ld: instantiate failed\n", id); failures++; return NULL; }
    static float zero[BLOCK];
    float out[8][BLOCK];
    float controls[PORTS];
    float latency = 0;
    uint8_t seq[64];
    for (int p = 0; p < PORTS; p++) controls[p] = 0;
    // audio outputs first (no inputs for an instrument), then control ports with their defaults set by the host:
    // here we leave the controls unconnected except the ones the plugin reads as NULL-safe.
    for (int c = 0; c < outs; c++) desc->connect_port(inst, c, out[c]);
    desc->connect_port(inst, latencyPort, &latency);
    desc->connect_port(inst, eventsPort, seq);
    desc->activate(inst);
    uint32_t seqType = map(NULL, "http://lv2plug.in/ns/ext/atom#Sequence");
    uint32_t midiType = map(NULL, "http://lv2plug.in/ns/ext/midi#MidiEvent");
    float peakOn = 0, peakOff = 0;
    for (int b = 0; b < 400; b++) {
        if (b == 0) midi(seq, seqType, midiType, 0x90, 60 + (uint8_t)id, 100);
        else if (b == 100) midi(seq, seqType, midiType, 0x80, 60 + (uint8_t)id, 0);
        else { memset(seq, 0, 16); ((uint32_t *)seq)[0] = 8; ((uint32_t *)seq)[1] = seqType; }
        desc->run(inst, BLOCK);
        for (int i = 0; i < BLOCK; i++) {
            float v = fabsf(out[0][i]);
            if (b < 100 && v > peakOn) peakOn = v;
            if (b > 380 && v > peakOff) peakOff = v;
        }
    }
    (void)zero;
    desc->deactivate(inst);
    desc->cleanup(inst);
    printf("instance %ld: peak while held %.3f, peak after release %.6f\n", id, peakOn, peakOff);
    if (peakOn < 0.01f || peakOff > 0.001f) failures++;
    return NULL;
}

int main(int argc, char **argv) {
    if (argc < 5) { fprintf(stderr, "usage: %s <binary> <outputs> <events port> <latency port>\n", argv[0]); return 2; }
    void *h = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!h) { fprintf(stderr, "%s\n", dlerror()); return 1; }
    const LV2_Descriptor *(*get)(uint32_t) = (const LV2_Descriptor *(*)(uint32_t))dlsym(h, "lv2_descriptor");
    if (!get) { fprintf(stderr, "no lv2_descriptor\n"); return 1; }
    desc = get(0);
    if (!desc) { fprintf(stderr, "no plugin 0\n"); return 1; }
    printf("plugin %s\n", desc->URI);
    outs = atoi(argv[2]); eventsPort = atoi(argv[3]); latencyPort = atoi(argv[4]);
    pthread_t t[4];
    for (long i = 0; i < 4; i++) pthread_create(&t[i], NULL, worker, (void *)i);
    for (int i = 0; i < 4; i++) pthread_join(t[i], NULL);
    dlclose(h);
    printf(failures ? "FAILED\n" : "OK\n");
    return failures != 0;
}
