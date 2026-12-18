# Dexter on Android

Predict the next mouse step on a desktop screenshot with [Dexter-1-0.8B](https://huggingface.co/SteelmanLabs/Dexter-1-0.8B), a model for computer use by Steelman Labs. The app runs our [LiteRT conversion](https://huggingface.co/mlboydaisuke/Dexter-1-0.8B-LiteRT) on an arm64 Android phone's GPU. It shows a screenshot and an instruction such as `Click the "Apply" button`. Tap **Find the next step**: the app draws a ring at the predicted point and shows the action and the task status, such as "move · in progress". It clicks nothing.

It ran on one phone, a Pixel 11 Pro with Android 17. Install the APK from the [Dexter 0.1 release](https://github.com/john-rocky/hfmodels-android/releases/tag/dexter-0.1):

```sh
adb install -r dexter-0.1.apk
```

The model is made for desktop screens and a mouse. It is not a way to operate the phone's own screen. The only screenshots are the two bundled examples; there is no way to load your own yet.

## Install

You need an arm64 phone with Android 9 or later and room for the model files, about 2.47 GB.

To build it instead, use JDK 17, Android SDK 35 with Build-Tools 35.0.0, NDK 28.2.13676358 and CMake 3.22.1. Run Gradle in this directory, which is its own project.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

If the release APK is installed, uninstall it first: your build is signed with a different key. Uninstalling also removes the downloaded model.

Open **Dexter** and tap **Download model**. The app downloads the five model files from the model page at a fixed commit and checks their SHA-256. Wait for "Model ready". Keep the app open while it downloads; it keeps the screen on.

## Use it

Tap **Example 1** or **Example 2**. Each one loads a desktop screenshot and its instruction. You can edit the instruction.

Tap **Find the next step**. A red ring marks the predicted point on the screenshot. Under it, the app shows the action and the task status. The status line under the buttons gives the point in screenshot pixels.

The action is one of move, hold, click, double click, right click, scroll up and scroll down. "move" is the model's `up`: a move to the point with the mouse buttons released. The status is in progress, complete or impossible.

The app clicks nothing. Tap **Find the next step** again for the step after it: that step takes the last point as the cursor position. For the first step, the cursor rests in the middle of the screenshot. Choosing an example starts over.

The model reads an earlier frame and the recent cursor movement. The app gives it the same screenshot again as the earlier frame, and a cursor that stays still. After the download, a step needs no network.

## When it does not work

- **Your own screenshots.** To try your own screenshot on a phone, use the Python command on the [model page](https://huggingface.co/mlboydaisuke/Dexter-1-0.8B-LiteRT#android-phone), which runs the graphs on the phone over `adb`.
- **Other phones.** The app needs the GPU to take each of the three graphs whole; it has no CPU fallback. When LiteRT reports that a graph did not go entirely to the GPU, loading stops with an error that says "the GPU could not take the whole graph". A GPU can also give wrong predictions without any error. On a phone other than the Pixel 11 Pro, compare a result with the model page's Android command with `--cpu`.
- **Long instructions.** The converted graphs take an input of fixed length. A long instruction stops with "The instruction is too long."
- **A missing or changed model file.** Each time the app starts, it checks the size and SHA-256 of each file before it loads the model. When a file is missing or has the wrong size, it asks you to tap **Download model**. When a file has the right size but the wrong SHA-256, it says "Tap Download model to fetch or repair" and names the file. When a file it has just downloaded fails the check, it says "Checksum failed for" the file; tap **Download model** to retry.
- **Memory.** How much free memory the app needs is not known: the phone's free memory during a step was not recorded, and the app has not been checked on a phone with less memory than the Pixel 11 Pro.

## Checked on a phone

On 2026-12-18 the 0.1 APK ran on a Pixel 11 Pro with Android 17, on its GPU. A script on a computer started the app over `adb` with its launch options and took screenshots. The app downloaded the five model files itself and showed "Model ready".

On Example 1 (`Click the "Apply" button`), step 1 was "move · in progress" at (652, 692), and the ring sat on the Apply button. Step 2, from that point, was "click · in progress" at (641, 696). The model page's own GPU run on a Pixel 11 Pro gives the same action and status for step 1, and a point less than 0.05 px from the app's unrounded point (x=652.1603, y=692.92346).

In a later run the same day, started without the model, the app showed "Tap Download model (2468 MB)". After the download, one byte of the downloaded tokenizer file was changed and its size kept. The app then refused to load the model and said "Tap Download model to fetch or repair tokenizer.json." Started with `--ez download true`, which runs the same download as **Download model**, the app fetched the file again and showed "Model ready". On Example 2 (`Click the "Update" button`), step 1 was "move · in progress" at (1353, 723), with the ring on the Update button, and step 2 was "click · in progress" at (1357, 727).

## How it works

The app prepares the model's input and reads its output in Kotlin on the CPU, the way the model page's `run_dexter.py` does: the tokenizer, the screenshot and the crop around the cursor, and the heads that turn the language model's output into the point, the action and the status. The three `.tflite` graphs run on the GPU through the LiteRT 2.4.2 C API, the way the model page's `replay.cc` does.

Launch options drive the app without taps: `--es example apply` or `--es example update`, `--ez download true` and `--ei steps N`.

## Tests

The tests run on a computer. `ScreenTest` compares the app's screenshot resizing and image patches with the model page's `run_dexter.py` on random pictures. `BpeTest` compares the app's token ids with the Hugging Face tokenizers library. `BpeTest` needs the tokenizer, downloaded here with the Hugging Face CLI (`pip install -U huggingface_hub`); without it, the test is skipped.

```sh
hf download mlboydaisuke/Dexter-1-0.8B-LiteRT processor/tokenizer.json --revision 04bca04c2b948153e6475ff8067accd8d26ba7ad --local-dir model
./gradlew -Pdexter.tokenizer="$PWD/model/processor/tokenizer.json" :app:testDebugUnitTest
```

## License

The sample's code is Apache-2.0. The model and its tokenizer are under Apache-2.0, the license of [the original model](https://huggingface.co/SteelmanLabs/Dexter-1-0.8B); [NOTICE](NOTICE) has the details.
