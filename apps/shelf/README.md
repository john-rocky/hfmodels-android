# Model Shelf

Model Shelf runs Hugging Face models on an Android phone. Use **Talk** to chat and **Look** to ask questions about a photo. Each of them shows the code to do the same in your own app.

The device check below passed on a Pixel 8a on 2026-12-17, with both models on the CPU.

Connect the phone over USB with USB debugging on, and run this from the root of this repository:

```sh
./gradlew :apps:shelf:installDebug
```

The phone needs:

- Android 12 (API 31) or newer and a 64-bit ARM processor (`arm64-v8a`).
- Free storage for each model (1.80 GB for Talk, 1.70 GB for Look). Leave 256 MiB of free space beyond what is still to download.
- A network connection to download each model. After that, the model answers without a network.

When a download or an answer fails, the app says what to do and shows the SDK's error code, if there is one. [`docs/errors.md`](../../docs/errors.md) explains each code.

## Screens

- **Wall**: one answer from each model to an example question, with the phone and processor that produced it. Tap a card to open Talk or Look with the example question filled in.
- **Shelf**: each model's purpose, download size, licence and the phones where it passed its checks. Tap **Download**, **Continue download** or **Delete**, then confirm. While a download runs, **Cancel download** stops it.
- **Talk**: a chat with LFM3-1.7B. Tap one of three examples to fill in the question. **Think first** lets the model reason before it answers.
- **Look**: questions to MiniCPM-V-4.7-1B about a photo. Choose an example photo, pick one from the phone or take one, then ask about it and follow up.

On Talk and Look, **Stop** ends an answer early. Under a finished answer, the app shows how long the first output took and which processor ran the model, and an estimate of the generation speed when it can measure one.

## Models

| Screen | Model | Variant | Download | Licence |
|---|---|---|---|---|
| Talk | [`litert-community/LFM3-1.7B-LiteRT`](https://huggingface.co/litert-community/LFM3-1.7B-LiteRT) | `int8_ekv4096` | 1.80 GB | [LFM Open License v1.0](https://huggingface.co/LiquidAI/LFM3-1.7B/blob/main/LICENSE) |
| Look | [`litert-community/MiniCPM-V-4.7-1B`](https://huggingface.co/litert-community/MiniCPM-V-4.7-1B) | `vl_int8vis` | 1.70 GB | Apache 2.0 |

When you ask a model that is not on the phone yet, or tap **Download** on Shelf, a sheet shows its size and licence, and the download starts only after you confirm. The model downloads from Hugging Face into the app's private storage, and the SDK checks each file's checksum before the model loads.

## Use in my app

On Talk and Look, **Use in my app** opens a sheet where you can copy three things:

- **Gradle**: the SDK's dependency line.
- **Model**: the `ModelRef` (the SDK's model reference) with the Hugging Face model id, the exact commit to download from and the variant.
- **Kotlin**: a function that loads the model and calls `onText` with each piece of the answer as it arrives. The Look function takes one photo and one question. The **Copy** button of this block includes the imports.

The sheet also links to the [setup guide](../../docs/getting-started.md) and to the source of the screen. The copyable functions come from [`TalkSnippet.kt`](src/main/kotlin/io/github/johnrocky/modelshelf/snippets/TalkSnippet.kt) and [`LookSnippet.kt`](src/main/kotlin/io/github/johnrocky/modelshelf/snippets/LookSnippet.kt).

The app builds the SDK from this repository. When the SDK version ends in `-SNAPSHOT`, the sheet drops that suffix from the Gradle line and says that version is not on Maven Central yet. [The main README](../../README.md#add-it) has the line for the current release.

## Device check

[`ShelfDeviceCheck.kt`](src/androidTest/kotlin/io/github/johnrocky/modelshelf/ShelfDeviceCheck.kt) taps through the app on the connected phone. On Talk, it asks addition questions with Think first off and on, stops one answer while the model thinks and one while it writes the answer, and sends the first example. It opens **Use in my app** on Talk. On Look, it asks about the sign photo and follows up, tries the chess photo and returns to the sign. Then it switches back to Talk and back to Look. Last, it runs the Talk and Look functions from that sheet.

```sh
./gradlew :apps:shelf:assembleDebug :apps:shelf:assembleDebugAndroidTest
adb install -r -t apps/shelf/build/outputs/apk/debug/shelf-debug.apk
adb install -r -t apps/shelf/build/outputs/apk/androidTest/debug/shelf-debug-androidTest.apk
adb shell am instrument -w -e class io.github.johnrocky.modelshelf.ShelfDeviceCheck \
    io.github.johnrocky.modelshelf.s1.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s hfmodels-check | grep RESULT
```

If a model is not on the phone yet, the check confirms its download the first time it asks that model. A pass ends the output of the `am instrument` command with `OK (3 tests)`. The last command shows the `RESULT` lines still in the phone's log, which can include earlier runs. Each step reports `ok=true` or `ok=false`, with the model's answer where there is one; model loads and closes have their own lines.

The three example photos are CC0 1.0. [`samples/look/tools/examples.json`](../../samples/look/tools/examples.json) lists where each one comes from.
