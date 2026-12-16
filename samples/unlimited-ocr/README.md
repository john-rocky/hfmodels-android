# Unlimited OCR on Android

Read a photo of a page on an arm64 phone with Android 13 or later, using [Unlimited-OCR](https://huggingface.co/litert-community/Unlimited-OCR) or [Unlimited-OCR-2](https://huggingface.co/litert-community/Unlimited-OCR-2). The sample runs the vision encoder on the CPU and uses four CPU threads for the decoder.

With a model installed, choose it in the app, tap **Choose photo** to pick a page from your photos, then tap **Read page**. While the model reads, its text appears under the page as it arrives, and each region's box and label are drawn on the page as soon as the model has written them. The text under the page is the reply without its layout tags, with one line per table row. If the page itself has a less-than sign (`<`), some of its text can be missing there; **Show raw output** has all of it. When the read ends, tap **Full-width page** for a larger view, or **Show raw output** to scroll through, select, or copy the full reply, including layout tags, tables as HTML, and formulas as LaTeX.

The time on screen runs from the tap through the last text from the model. It also shows engine start time when the read loads an engine. Under the `UnlimitedOCR` tag, each completed read logs the engine start time, the first-token time that LiteRT-LM reports (shorter than the wait before the first text on screen), the decode rate and token count, and the total time. If the runtime cannot report a token count, the log gives the output character count. If it cannot time the first token, the log gives the time from sending the image to receiving the first text when available. For a read that loads an engine, the log also gives the time from the start of engine creation to the last text.

## Build and install

Use JDK 17 and Android SDK 36. Open this directory as its own Gradle project. The Gradle wrapper and dependencies need a network connection on a clean setup.

```sh
./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Or install the built APK from the [Page Reader 0.7 release](https://github.com/john-rocky/hfmodels-android/releases/tag/page-reader-0.7) with `adb install -r page-reader-0.7.apk`.

Download either or both pinned files with the Hugging Face CLI (`pip install -U huggingface_hub`). The model files stay outside the APK.

The sample uses LiteRT-LM 0.19.1. The Unlimited-OCR-2 repository also has `Unlimited-OCR-2_int8_litert-lm-0.20.1.litertlm`, which was made for LiteRT-LM 0.20.1; this sample does not use it.

```sh
hf download litert-community/Unlimited-OCR Unlimited-OCR_int8.litertlm --revision 097bcdfcb0c790110d75fa8080e18f25516fc8a7 --local-dir models
hf download litert-community/Unlimited-OCR-2 Unlimited-OCR-2_int8.litertlm --revision 4974d814117239b25e9120621f5c014001e49253 --local-dir models
```

With the debug app installed and closed, use USB debugging to copy the model you downloaded. Repeat with the other filename to use both.

```sh
app=io.github.johnrocky.hfmodels.samples.unlimitedocr
file=Unlimited-OCR-2_int8.litertlm
adb shell "run-as $app mkdir -p files/unlimited-ocr" &&
adb shell -T "run-as $app sh -c 'cat > files/unlimited-ocr/$file.partial'" < "models/$file" &&
adb shell "run-as $app mv files/unlimited-ocr/$file.partial files/unlimited-ocr/$file"
```

The app checks the pinned size and SHA-256 the first time it reads a model file. It saves the verified path, size, modification time, and digest in private app storage. Later reads skip hashing while the file's size and modification time match the record. If either changes, the app checks the file again. A missing or mismatched file is rejected. Keep about 8.2 GB of storage free for each model: 3.8 GB for the file and about 4.4 GB for the runtime's weight cache. Phones that run out of memory or storage may fail during loading or reading. Try one installed model first.

## Checked on a phone

On 2026-12-16, version 0.7 read three made-up pages (an invoice, a notice and a timetable) with Unlimited-OCR-2 on a Snapdragon Galaxy S26 (Android 16), and the text on screen matched the pages. With the Unlimited-OCR file not on the phone, the app named the file to install. Before trying an 8 GB phone, read the known runtime issues on the [model page](https://huggingface.co/litert-community/Unlimited-OCR-2).

## What the model receives

The app uses Android's photo picker and applies the photo's EXIF orientation through ImageDecoder. It subsamples unusually large photos during decoding to bound memory, then bicubically fits the photo onto a gray 1,024 × 1,024 square while keeping its aspect ratio.

The app keeps the loaded engine for repeat reads. Reading with the other model closes the active engine before loading the other one. Every read starts a new conversation and sends only the prepared picture. The model file adds its fixed instruction (`document parsing.` for Unlimited-OCR and `Multi page parsing.` for Unlimited-OCR-2, with its page marker). The runtime uses the default greedy sampler and a no-repeat rule of 35 tokens within a 128-token window.

The replies under `app/src/test/resources/ocr` are the models' own output on a made-up page and four public-domain pages; `clean_v1.txt` and `clean_v2.txt` are empty, for the case with no reply.

The app has no internet permission. Use a photo already on the phone to keep the full workflow offline after setup. It reads one page at a time. Android phones without the system photo picker, and PDFs or other non-image documents, are outside the sample's supported inputs.
