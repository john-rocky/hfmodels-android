# Nemotron Parse on Android

Turn a photo of a document page into its titles, paragraphs and tables, in reading order, on an arm64 Android phone's CPU with [NVIDIA Nemotron Parse 2.0](https://huggingface.co/litert-community/NVIDIA-Nemotron-Parse-2.0) and LiteRT. The app draws a colored box on the page for each block it reads, and lists the block under the page: text as text, a table as a grid.

It is slow: a page took about 3 to 4 minutes on a Galaxy S26. No block appears until the model has looked at the whole page; then each block appears as soon as the model has written it. The model page also has a command-line route on that phone's GPU that took 58 to 81 seconds a page; this app does not use it.

## Install

You need an arm64 phone with Android 8.0 or later and about 6.5 GB of free storage: 3.6 GB for the model and 2.9 GB for the packed weights that the first page writes. The app's memory use reached 6.3 GB on a Galaxy S26, on the first page, and 4.7 GB on later pages; the app has not been checked on a phone with 8 GB of memory.

Install the APK from the [Nemotron Parse 0.2 release](https://github.com/john-rocky/hfmodels-android/releases/tag/nemotron-parse-0.2):

```sh
adb install -r nemotron-parse-0.2.apk
```

To build it instead, use JDK 17 and Android SDK 35 with Build-Tools 35.0.0, and run Gradle in this directory, which is its own project.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

If the release APK is installed, uninstall it first: your build is signed with a different key. Uninstalling also removes the downloaded model.

Open **Nemotron Parse** and tap **Download model**. The app downloads the three model files and the tokenizer from the model page and checks their SHA-256; wait for "Model ready". If the download stops, tap the button again to resume it. Keep the app open while it downloads and while it reads a page; it keeps the screen on.

## Use it

Tap **Choose photo** or **Take photo**, or one of the two example pages. The model needs no network after the download.

Tap a box on the page to jump to its block in the list, or a block to mark its box. **Copy source** on the marked block copies it as the model wrote it, markup included: Markdown for text, LaTeX for a table. A symbol the model cannot name shows as `\<|unk|\>`.

The publisher recommends page images from 1,024 × 1,280 to 1,664 × 2,048 pixels. A larger photo is scaled down to fit and a smaller one is centered on a white page. A page ends at 1,024 new tokens, so a dense page can be cut short.

## Checked on a phone

On 2026-12-17 the 0.2 APK read three made-up page images (an invoice, a notice and a timetable, drawn on a computer at 1,400 × 1,000 pixels each) one after another on a Snapdragon Galaxy S26 with Android 16. The text and the cells of both tables matched the pages, except that the space after the colon is missing in two lines of the invoice ("Bill to:Fernlow" and "Amount due:$910.00"). The headings of the notice and the timetable came out as Section-header, not Title. No camera photo has been tried. The APK had downloaded the model itself; stopped once partway, the download resumed with the next tap and finished.

## Tests

The tests compare the app's page tensor, decoded text and boxes with the publisher's reference code on five pages. They need the tokenizer, downloaded here with the Hugging Face CLI (`pip install -U huggingface_hub`):

```sh
hf download litert-community/NVIDIA-Nemotron-Parse-2.0 scripts/tokenizer.json --local-dir model
./gradlew -Pparse.tokenizer="$PWD/model/scripts/tokenizer.json" :app:testDebugUnitTest :app:lintDebug
```

## License

The sample's code is Apache-2.0. The model is under [OpenMDW-1.1](https://huggingface.co/litert-community/NVIDIA-Nemotron-Parse-2.0/blob/main/LICENSE) and its tokenizer under CC BY 4.0; [NOTICE](NOTICE) has the details.
