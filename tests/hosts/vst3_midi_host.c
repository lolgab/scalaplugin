// A minimal VST3 host for tests (macOS and Linux): checks the MIDI controller parameters that
// IMidiMapping names and the program change parameter, then plays a note with and without a pitch
// bend sent the way hosts send it (as a change of the mapped parameter) and compares the pitches.
//
//   cc vst3_midi_host.c -o vst3_midi_host -ldl -lm
//   ./vst3_midi_host "<bundle>/Contents/<arch>/<binary>"
//
// Exits non-zero on any failure.

#include <dlfcn.h>
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef int32_t tresult;
typedef struct FUnknown { void **vt; } FUnknown;
#define CALL(obj, idx, type, ...) ((type)((FUnknown *)(obj))->vt[idx])(obj, ##__VA_ARGS__)

// INLINE_UID outside Windows: four big-endian 32-bit words
static void uid(uint8_t out[16], uint32_t a, uint32_t b, uint32_t c, uint32_t d) {
    uint32_t w[4] = {a, b, c, d};
    for (int i = 0; i < 4; i++)
        for (int j = 0; j < 4; j++) out[i * 4 + j] = (uint8_t)(w[i] >> (24 - 8 * j));
}

static int failures;
#define CHECK(cond, ...) do { if (!(cond)) { failures++; printf("FAIL: " __VA_ARGS__); printf("\n"); } } while (0)

// ---- host objects: IEventList, IParameterChanges, IParamValueQueue (one point each) ----

typedef struct {
    int32_t busIndex, sampleOffset;
    double ppqPosition;
    uint16_t flags, type;
    int32_t pad;
    int16_t channel, pitch;
    float tuning, velocity;
    int32_t length, noteId;
    uint8_t rest[4];
} Event;
_Static_assert(sizeof(Event) == 48, "VST3 Event is 48 bytes");

static tresult noInterface(void *t, const uint8_t *iid, void **obj) { (void)t; (void)iid; *obj = NULL; return -1; }
static uint32_t one(void *t) { (void)t; return 1; }

typedef struct { void **vt; Event ev; int count; } EventList;
static int32_t evCount(EventList *t) { return t->count; }
static tresult evGet(EventList *t, int32_t i, Event *e) { if (i >= t->count) return 1; *e = t->ev; return 0; }
static tresult evAdd(EventList *t, Event *e) { (void)t; (void)e; return 1; }
static void *eventListVt[] = {noInterface, one, one, evCount, evGet, evAdd};

typedef struct { void **vt; int32_t id; double value; } Queue;
static int32_t qId(Queue *t) { return t->id; }
static int32_t qCount(Queue *t) { (void)t; return 1; }
static tresult qGet(Queue *t, int32_t i, int32_t *offset, double *v) { if (i) return 1; *offset = 0; *v = t->value; return 0; }
static tresult qAdd(Queue *t, int32_t o, double v, int32_t *i) { (void)t; (void)o; (void)v; (void)i; return 1; }
static void *queueVt[] = {noInterface, one, one, qId, qCount, qGet, qAdd};

typedef struct { void **vt; Queue *q; int count; } Changes;
static int32_t chCount(Changes *t) { return t->count; }
static void *chGet(Changes *t, int32_t i) { return i < t->count ? t->q : NULL; }
static void *chAdd(Changes *t, const int32_t *id, int32_t *i) { (void)t; (void)id; (void)i; return NULL; }
static void *changesVt[] = {noInterface, one, one, chCount, chGet, chAdd};

typedef struct {
    int32_t processMode, symbolicSampleSize, numSamples, numInputs, numOutputs;
    void *inputs, *outputs, *inputParameterChanges, *outputParameterChanges, *inputEvents, *outputEvents,
        *processContext;
} ProcessData;
typedef struct { int32_t numChannels; uint64_t silenceFlags; float **channelBuffers32; } AudioBusBuffers;
typedef struct { int32_t processMode, symbolicSampleSize, maxSamplesPerBlock; double sampleRate; } ProcessSetup;

static uint8_t IID_IComponent[16], IID_IAudioProcessor[16], IID_IEditController[16], IID_IMidiMapping[16];

/** Plays note 69 for one second, with `bendId` set to `bend` (or no change if bendId < 0); returns the pitch. */
static double play(FUnknown *factory, const uint8_t cid[16], int32_t bendId, double bend) {
    FUnknown *comp = NULL;
    if (CALL(factory, 6, tresult (*)(void *, const void *, const void *, void **), cid, IID_IComponent,
             (void **)&comp) != 0 || !comp) {
        CHECK(0, "createInstance");
        return 0;
    }
    CALL(comp, 3, tresult (*)(void *, void *), NULL); // initialize
    FUnknown *proc = NULL;
    CALL(comp, 0, tresult (*)(void *, const void *, void **), IID_IAudioProcessor, (void **)&proc);
    const double rate = 48000;
    const int block = 480;
    ProcessSetup setup = {0, 0, block, rate};
    CHECK(CALL(proc, 7, tresult (*)(void *, ProcessSetup *), &setup) == 0, "setupProcessing");
    CALL(comp, 11, tresult (*)(void *, uint8_t), 1); // setActive
    CALL(proc, 8, tresult (*)(void *, uint8_t), 1); // setProcessing

    float left[480], right[480];
    float *chans[2] = {left, right};
    AudioBusBuffers out = {2, 0, chans};
    EventList events = {eventListVt, {0}, 1};
    events.ev.type = 0; // kNoteOnEvent
    events.ev.pitch = 69;
    events.ev.velocity = 1;
    events.ev.noteId = -1;
    Queue q = {queueVt, bendId, bend};
    Changes changes = {changesVt, &q, bendId >= 0 ? 1 : 0};
    ProcessData data = {0, 0, block, 0, 1, NULL, &out, &changes, NULL, &events, NULL, NULL};

    int crossings = 0;
    float prev = 0;
    const int blocks = (int)(rate / block);
    for (int b = 0; b < blocks; b++) {
        CHECK(CALL(proc, 9, tresult (*)(void *, ProcessData *), &data) == 0, "process");
        events.count = 0;
        changes.count = 0;
        for (int i = 0; i < block; i++) {
            if (b > 0 && prev < 0 && left[i] >= 0) crossings++;
            prev = left[i];
        }
    }
    CALL(proc, 8, tresult (*)(void *, uint8_t), 0);
    CALL(comp, 11, tresult (*)(void *, uint8_t), 0);
    CALL(proc, 2, uint32_t (*)(void *));
    CALL(comp, 4, tresult (*)(void *)); // terminate
    CALL(comp, 2, uint32_t (*)(void *));
    return crossings * (double)blocks / (blocks - 1); // per second
}

int main(int argc, char **argv) {
    if (argc != 2) {
        fprintf(stderr, "usage: %s <plugin binary>\n", argv[0]);
        return 2;
    }
    uid(IID_IComponent, 0xE831FF31, 0xF2D54301, 0x928EBBEE, 0x25697802);
    uid(IID_IAudioProcessor, 0x42043F99, 0xB7DA453C, 0xA569E79D, 0x9AAEC33D);
    uid(IID_IEditController, 0xDCD7BBE3, 0x7742448D, 0xA874AACC, 0x979C759E);
    uid(IID_IMidiMapping, 0xDF0FF9F7, 0x49B74669, 0xB63AB732, 0x7ADBF5E5);

    void *lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!lib) { fprintf(stderr, "%s\n", dlerror()); return 1; }
    FUnknown *(*getFactory)(void) = (FUnknown * (*)(void)) dlsym(lib, "GetPluginFactory");
    FUnknown *factory = getFactory ? getFactory() : NULL;
    if (!factory) { fprintf(stderr, "no factory\n"); return 1; }
    uint8_t classInfo[116];
    CALL(factory, 5, tresult (*)(void *, int32_t, void *), 0, classInfo); // getClassInfo(0)
    printf("class %s\n", (char *)classInfo + 52);

    FUnknown *comp = NULL;
    CALL(factory, 6, tresult (*)(void *, const void *, const void *, void **), classInfo, IID_IComponent,
         (void **)&comp);
    CALL(comp, 3, tresult (*)(void *, void *), NULL);
    FUnknown *ctrl = NULL, *mapping = NULL;
    CALL(comp, 0, tresult (*)(void *, const void *, void **), IID_IEditController, (void **)&ctrl);
    CALL(comp, 0, tresult (*)(void *, const void *, void **), IID_IMidiMapping, (void **)&mapping);
    CHECK(ctrl && mapping, "IEditController %p, IMidiMapping %p", (void *)ctrl, (void *)mapping);
    if (!ctrl || !mapping) return 1;

    int32_t count = CALL(ctrl, 8, int32_t (*)(void *));
    int32_t bendId = -1, modId = -1;
    CHECK(CALL(mapping, 3, tresult (*)(void *, int32_t, int16_t, int16_t, int32_t *), 0, 0, 129, &bendId) == 0,
          "pitch bend mapped");
    CHECK(CALL(mapping, 3, tresult (*)(void *, int32_t, int16_t, int16_t, int32_t *), 0, 15, 1, &modId) == 0,
          "CC 1 on channel 16 mapped");
    int32_t none;
    CHECK(CALL(mapping, 3, tresult (*)(void *, int32_t, int16_t, int16_t, int32_t *), 1, 0, 1, &none) != 0,
          "bus 1 not mapped");
    // every mapped id is a parameter the controller lists, hidden
    int foundBend = 0, foundMod = 0;
    uint8_t info[792];
    for (int32_t i = 0; i < count; i++) {
        CALL(ctrl, 9, tresult (*)(void *, int32_t, void *), i, info);
        int32_t id = *(int32_t *)info, flags = *(int32_t *)(info + 788);
        if (id == bendId) { foundBend = 1; CHECK(flags & 16, "pitch bend parameter hidden"); }
        if (id == modId) foundMod = 1;
    }
    CHECK(foundBend && foundMod, "mapped parameters listed (%d parameters)", count);
    CHECK(fabs(CALL(ctrl, 14, double (*)(void *, int32_t), bendId) - 0.5) < 1e-9, "pitch bend starts centered");

    // the program change parameter applies a preset: the second one ("Pluck") sets the cut-off to 2500 Hz
    int32_t programId = -1, cutoffId = -1, programSteps = 0;
    for (int32_t i = 0; i < count; i++) {
        CALL(ctrl, 9, tresult (*)(void *, int32_t, void *), i, info);
        int32_t id = *(int32_t *)info, flags = *(int32_t *)(info + 788);
        if (flags & (1 << 15)) { programId = id; programSteps = *(int32_t *)(info + 772); }
        if (*(uint16_t *)(info + 4) == 'C' && *(uint16_t *)(info + 6) == 'u') cutoffId = id; // "Cutoff"
    }
    CHECK(programId >= 0 && cutoffId >= 0 && programSteps == 3, "program and cut-off parameters found");
    if (programId >= 0 && cutoffId >= 0) {
        CALL(ctrl, 15, tresult (*)(void *, int32_t, double), programId, 1.0 / programSteps);
        uint16_t text[128] = {0};
        double cutoff = CALL(ctrl, 14, double (*)(void *, int32_t), cutoffId);
        CALL(ctrl, 10, tresult (*)(void *, int32_t, double, void *), cutoffId, cutoff, text);
        char ascii[128];
        for (int i = 0; i < 128; i++) ascii[i] = (char)text[i];
        CHECK(!strcmp(ascii, "2500"), "program 1 sets the cut-off to 2500, got '%s'", ascii);
        CALL(ctrl, 15, tresult (*)(void *, int32_t, double), programId, 0.0);
    }
    CALL(ctrl, 2, uint32_t (*)(void *));
    CALL(mapping, 2, uint32_t (*)(void *));
    CALL(comp, 4, tresult (*)(void *));
    CALL(comp, 2, uint32_t (*)(void *));

    double plain = play(factory, classInfo, -1, 0);
    double up = play(factory, classInfo, bendId, 1.0); // +2 semitones
    double down = play(factory, classInfo, bendId, 0.0); // -2 semitones
    printf("pitch: %.1f Hz, bent up %.1f Hz, bent down %.1f Hz, %d parameters\n", plain, up, down, count);
    CHECK(fabs(plain - 440) < 3, "note 69 plays at 440 Hz");
    CHECK(fabs(up / plain - pow(2, 2.0 / 12)) < 0.01, "bend up by two semitones");
    CHECK(fabs(down / plain - pow(2, -2.0 / 12)) < 0.01, "bend down by two semitones");
    printf(failures ? "FAILED\n" : "OK\n");
    return failures ? 1 : 0;
}
