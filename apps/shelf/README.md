# Model Shelf

Model Shelf runs Hugging Face models on an Android phone. Use **Talk** to chat, **Look** to ask questions about a photo, **Listen** to turn your speech into text, and **Read to me** to hear your text in an English voice. Each of them shows the code to do the same in your own app.

The device check below passed on a Pixel 8a and a Pixel 11 Pro on 2026-12-18, with all four models on the CPU.

Connect the phone over USB with USB debugging on, and run this from the root of this repository:

```sh
./gradlew :apps:shelf:installDebug
```

The phone needs:

- Android 12 (API 31) or newer and a 64-bit ARM processor (`arm64-v8a`).
- Free storage for each model (1.80 GB for Talk, 1.70 GB for Look, 615.5 MB for Listen, 294.8 MB for Read to me). Leave 256 MiB of free space beyond what is still to download.
- A network connection to download each model. After that, the model runs without a network.
- For Listen, a microphone. The app asks for permission to use it when you tap **Start**.

When something fails, the app says what to do. For a failed download, and for a failed answer on Talk or Look, it also shows the SDK's error code. [`docs/errors.md`](../../docs/errors.md) explains each code.

## Screens

- **Wall**: one answer each from the Talk and Look models to an example question, with the phone and processor that produced it. Tap a card to open Talk or Look with the example question filled in.
- **Shelf**: each model's purpose, download size, licence and the phones where it passed its checks. Tap **Download**, **Continue download** or **Delete**, then confirm. While a download runs, **Cancel download** stops it. **Open Talk**, **Open Look**, **Open Listen** and **Open Read to me** go to each screen.
- **Talk**: a chat with LFM3-1.7B. Tap one of three examples to fill in the question. **Think first** lets the model reason before it answers.
- **Look**: questions to MiniCPM-V-4.7-1B about a photo. Choose an example photo, pick one from the phone or take one, then ask about it and follow up.
- **Listen**: English speech to text with Parakeet TDT 0.6B v3. Tap **Start** and speak. The text appears as you talk, and the words the model may still change are shown lighter. Tap **Stop** to finish, then **Copy** puts the text on the clipboard and **Clear** removes it. If you deny the microphone permission, **App settings** opens the app's page in the phone's settings.
- **Read to me**: text to speech with Kokoro-82M. Keep the example text or type your own, choose the voice `af_heart` or `am_adam`, and tap **Speak**. While the voice plays, the word being spoken is highlighted when the model gives word timings. **Stop** ends it. If the first piece of audio takes at least as long to make as it takes to play, the app prepares the whole text first and shows a progress bar.

On Talk and Look, **Stop** ends an answer early. Under a finished answer, the app shows how long the first output took and which processor ran the model, and an estimate of the generation speed when it can measure one. Leaving Listen or Read to me, or leaving the app, stops listening or reading.

## Models

| Screen | Model | Variant | Download | Licence |
|---|---|---|---|---|
| Talk | [`litert-community/LFM3-1.7B-LiteRT`](https://huggingface.co/litert-community/LFM3-1.7B-LiteRT) | `int8_ekv4096` | 1.80 GB | [LFM Open License v1.0](https://huggingface.co/LiquidAI/LFM3-1.7B/blob/main/LICENSE) |
| Look | [`litert-community/MiniCPM-V-4.7-1B`](https://huggingface.co/litert-community/MiniCPM-V-4.7-1B) | `vl_int8vis` | 1.70 GB | Apache 2.0 |
| Listen | [`mlboydaisuke/parakeet-tdt-0.6b-v3-8s-LiteRT`](https://huggingface.co/mlboydaisuke/parakeet-tdt-0.6b-v3-8s-LiteRT) | `8s_i8_stateful` | 615.5 MB | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
| Read to me | [`litert-community/Kokoro-82M`](https://huggingface.co/litert-community/Kokoro-82M) | `int8_fp16` | 294.8 MB | Apache 2.0 |

The Listen model is a rebuild of NVIDIA's [parakeet-tdt-0.6b-v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3).

When you ask a model that is not on the phone yet, or tap **Download** on Shelf, Listen or Read to me, a sheet shows its size and licence, and the download starts only after you confirm. The model downloads from Hugging Face into the app's private storage, and the SDK checks each file's checksum before the model loads.

## Use in my app

On each of the four screens, **Use in my app** opens a sheet where you can copy three things:

- **Gradle**: the SDK's dependency line, `hfmodels-litertlm` for Talk and Look and `hfmodels-mediapipe` for Listen and Read to me.
- **Model**: the `ModelRef` (the SDK's model reference) with the Hugging Face model id, the exact commit to download from and the variant.
- **Kotlin**: a function that loads the model and passes on the result as it arrives. The Talk and Look functions call `onText` with each piece of the answer, and the Look function takes one photo and one question. The Listen function takes 16 kHz mono audio as a `Flow<FloatArray>` of samples from −1 to 1 and calls `show` with each update of the text. The Read to me function takes the text and a voice and calls `onAudio` with each piece of audio. The **Copy** button of this block includes the imports.

The sheet also links to the [setup guide](../../docs/getting-started.md) and to the source of the screen. The copyable functions come from [`TalkSnippet.kt`](src/main/kotlin/io/github/johnrocky/modelshelf/snippets/TalkSnippet.kt), [`LookSnippet.kt`](src/main/kotlin/io/github/johnrocky/modelshelf/snippets/LookSnippet.kt), [`ListenSnippet.kt`](src/main/kotlin/io/github/johnrocky/modelshelf/snippets/ListenSnippet.kt) and [`SpeakSnippet.kt`](src/main/kotlin/io/github/johnrocky/modelshelf/snippets/SpeakSnippet.kt).

The app builds the SDK from this repository. When the SDK version ends in `-SNAPSHOT`, the sheet drops that suffix from the Gradle line and says that version is not on Maven Central yet. For Talk and Look, [the main README](../../README.md#add-it) has the line for the current release. `hfmodels-mediapipe`, which Listen and Read to me use, has not been released yet; until it is, their code runs only with the SDK built from this repository.

## Device check

[`ShelfDeviceCheck.kt`](src/androidTest/kotlin/io/github/johnrocky/modelshelf/ShelfDeviceCheck.kt) taps through the app on the connected phone. On Talk, it asks addition questions with Think first off and on, stops one answer while the model thinks and one while it writes the answer, and sends the first example. It opens **Use in my app** on Talk. On Look, it asks about the sign photo and follows up, tries the chess photo and returns to the sign. Then it switches back to Talk and back to Look. Next, it runs the Talk and Look functions from that sheet.

On Listen, it opens **Use in my app**, then feeds a speech recording to the screen in place of the microphone. It waits for live text, stops, copies and clears the text, then starts again and taps Back while it listens. Then it feeds one second of silence and checks that no text appears, switches to Talk and back, and transcribes the whole recording. It runs the Listen function from the sheet on the same recording and checks that the text is the same. On **Read to me**, it opens **Use in my app**, reads the example text with `af_heart` and checks that the audio is not silent. Then it starts `am_adam` and stops it. The check collects the audio instead of playing it, so the phone makes no sound.

The Listen steps need a speech recording of two minutes or less as a WAV file: 16 kHz, mono, 16-bit PCM. Copy it to a folder the app can read, such as `/data/local/tmp/shelf-speech` below, and pass that folder with `-e fixtures`; the check uses the largest `.wav` file there. Replace `reading.wav` below with your file:

```sh
./gradlew :apps:shelf:assembleDebug :apps:shelf:assembleDebugAndroidTest
adb install -r -t apps/shelf/build/outputs/apk/debug/shelf-debug.apk
adb install -r -t apps/shelf/build/outputs/apk/androidTest/debug/shelf-debug-androidTest.apk
adb shell mkdir -p /data/local/tmp/shelf-speech
adb push reading.wav /data/local/tmp/shelf-speech/
adb shell chmod -R a+rX /data/local/tmp/shelf-speech
adb shell am instrument -w -e class io.github.johnrocky.modelshelf.ShelfDeviceCheck \
    -e fixtures /data/local/tmp/shelf-speech \
    io.github.johnrocky.modelshelf.s1.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s hfmodels-check | grep RESULT
```

Without `-e fixtures`, the check skips the Listen steps and logs `RESULT step=listen skipped=placeholder supply=-e_fixtures_DIR`, so a pass without it has not tested Listen.

If a model is not on the phone yet, the check confirms its download the first time it needs that model. A pass ends the output of the `am instrument` command with `OK (3 tests)`. The last command shows the `RESULT` lines still in the phone's log, which can include earlier runs. A step that passes logs `ok=true`, with `answer=` when it returned text, and a step that fails logs `ok=false` with the error. Model loads and closes, skipped steps and measurements have lines of their own.

The three example photos are CC0 1.0. [`samples/look/tools/examples.json`](../../samples/look/tools/examples.json) lists where each one comes from.
