# scalaplugin

Audio plugins in Scala Native: VST3 and LV2 from one code base, for macOS, Windows and Linux on x86_64 and ARM64,
cross-compiled from any of them with [scalino](https://github.com/lolgab/scalino). GUIs with
[scalaui](https://github.com/lolgab/scalaui) (in progress, see [GUI](#gui)).

**Documentation: <https://lolgab.github.io/scalaplugin/>** (sources in `site/content`).

```scala
import scala.scalanative.unsafe.*
import scalaplugin.*
import scalaplugin.dsp.{Db, LinearSmoother}

final class Gain extends AudioPlugin:
  val gain = param(FloatParam("gain", "Gain", -60, 12, 0, unit = "dB"))
  private val smoother = LinearSmoother(rampMs = 20)

  override def prepare(sampleRate: Double, maxBlockSize: Int): Unit =
    smoother.prepare(sampleRate)
    smoother.reset(Db.toGain(gain.value))

  def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
    smoother.target = Db.toGain(gain.value)
    buffer.copyInputsToOutputs()
    for i <- buffer.indices do
      val g = smoother.next().toFloat
      for ch <- buffer.outChannels do buffer.out(ch)(i) *= g

object Gain:
  val descriptor = PluginDescriptor(PluginInfo(id = "com.example.gain", name = "Gain", vendor = "Example"))(Gain())

object Plugins extends PluginLibrary(Gain.descriptor):
  @exported("scalaplugin_init") def init(): Unit = install()
```

```sh
scalino package tools/bundle -o tools/bundle/bundle          # once
tools/bundle/bundle examples/gain --name "Scala Gain" --targets all --out dist
```

```
dist/Scala Gain.vst3/Contents/MacOS/ScalaGain            universal (x86_64 + arm64), ad-hoc signed
dist/Scala Gain.vst3/Contents/x86_64-win/Scala Gain.vst3
dist/Scala Gain.vst3/Contents/arm64-win/Scala Gain.vst3
dist/Scala Gain.vst3/Contents/x86_64-linux/Scala Gain.so
dist/Scala Gain.vst3/Contents/aarch64-linux/Scala Gain.so
dist/Scala Gain.vst3/Contents/Resources/moduleinfo.json
dist/lv2/<triple>/scala-gain.lv2/{manifest.ttl,plugins.ttl,scala-gain.{dylib,so,dll}}
```

The whole matrix builds on one Mac in about 20 seconds. Linux binaries need glibc 2.31 or newer.

## Status

| | |
|---|---|
| VST3 | effects and instruments, single component (processor + controller), parameters with sample-accurate changes, notes, MIDI controllers and pitch bend (`IMidiMapping`), bypass, presets as a program list (`IUnitInfo`), transport, state, buses and side chains, latency, `IPlugView` glue (waiting for scalaui). Steinberg's validator: 47/47 for both examples on macOS (universal), Linux and Windows, x86_64 and ARM64 |
| LV2 | audio, control ports, MIDI and `time:Position` atoms, `state:interface`, latency port, bypass (`lv2:enabled`), presets, any block size (split to `maxBlockLength`). Runs in lilv (`lv2apply`) on macOS and Linux arm64/x86_64; the MIDI test host plays notes from 4 threads |
| DSP | biquad and state variable filters, one-pole, delay line, ADSR, band-limited oscillators, smoothers |
| GUI | `Editor` API and VST3 `IPlugView` done; scalaui needs an embedded-view mode first ([prompt](prompts/scalaui-embedded-view.md)) |
| Platforms | builds for all six targets from one machine; all six tested (CI on native runners) |

What is missing to be on par with JUCE is listed in the [roadmap](https://lolgab.github.io/scalaplugin/roadmap.html).

## Layout

| module | contents |
|---|---|
| `modules/core` | the plugin API: `AudioPlugin`, parameters, presets, `AudioBuffer`, `Events`, `Transport`, state, `Editor`, the `scalaplugin.dsp` library; `scalaplugin_runtime.c` (runtime init, library pinning) |
| `modules/lv2` | LV2 binding (`lv2_descriptor`) and Turtle generator |
| `modules/vst3` | VST3 binding (`GetPluginFactory`, COM objects written in Scala) and `moduleinfo.json` generator |
| `modules/plugin` | `PluginLibrary`: depend on this one |
| `examples/gain`, `examples/synth` | an effect and a polyphonic instrument |
| `tools/bundle` | builds every target and assembles the bundles |
| `tests/hosts` | small C hosts used in tests |
| `prompts/` | bugs and features needed in scalino and scalaui, written as prompts to run there ([upstream work](https://lolgab.github.io/scalaplugin/upstream.html)) |
| `site/` | the documentation site: `python3 site/build.py`, then open `site/_site/index.html` |

## Rules for `process`

`process` runs on the host's audio thread. Scala Native has a garbage collector that stops every thread that runs
Scala code while it collects, so:

- do not allocate in `process` (no `new`, `Some`, tuples, boxing, string formatting): preallocate in `prepare`;
- do not lock, block, or do I/O;
- keep allocation low on the UI thread too: a collection triggered there also pauses the audio thread.

That does not mean writing C in Scala. `import scalaplugin.*` brings zero-cost idioms: `for i <- buffer.indices`,
`for e <- events`, `for v <- voices` on arrays, `voices.findOrElse(_.isFree)(...)`, `transport.tempo.getOrElse(120)`
and `buffer.out(ch)(i) *= g` all compile to plain loops and loads, with no closure and no allocation
([details](https://lolgab.github.io/scalaplugin/processing.html#the-rules-of-the-audio-thread)). Every API the
framework hands to `process` and everything in `scalaplugin.dsp` is allocation free.

## Testing

```sh
scalino test modules/core
tools/bundle/bundle examples/gain --name "Scala Gain" --targets host --out dist
validator "dist/Scala Gain.vst3"                        # VST3 SDK's validator
LV2_PATH=dist/lv2/<triple> lv2apply -i in.wav -o out.wav -c gain -6 <uri>
cc tests/hosts/lv2_midi_host.c -o lv2_midi_host && ./lv2_midi_host <synth LV2 binary> 2 11 10
cc tests/hosts/vst3_midi_host.c -o vst3_midi_host && ./vst3_midi_host <synth VST3 binary>
```

## GUI

Plugins return an `Editor` from `createEditor()`. The VST3 side (`IPlugView`, content scaling, resizing, Linux
`IRunLoop`) is implemented. The scalaui integration needs scalaui to open a view inside a host window without owning
the event loop; [prompts/scalaui-embedded-view.md](prompts/scalaui-embedded-view.md) describes what is needed. The
LV2 UI (`lv2ui_descriptor`) comes with it.

## License

MIT. The VST3 interfaces are reimplemented from the [VST3 SDK](https://github.com/steinbergmedia/vst3sdk) headers, which are MIT licensed since SDK 3.8.
