package io.github.johnrocky.hfmodels.samples.unlimitedocr

// File pins come from the Hub API at the listed revisions.
enum class OcrModel(
  val repo: String,
  val revision: String,
  val fileName: String,
  val bytes: Long,
  val sha256: String,
  val maxOutputTokens: Int,
) {
  V1(
    "litert-community/Unlimited-OCR",
    "097bcdfcb0c790110d75fa8080e18f25516fc8a7",
    "Unlimited-OCR_int8.litertlm",
    3795861504L,
    "3ab6cbbc548c8b56c0885673a18231fd086bfbfbf38f70e1d3a1269523fa310c",
    3819,
  ),
  V2(
    "litert-community/Unlimited-OCR-2",
    "4974d814117239b25e9120621f5c014001e49253",
    "Unlimited-OCR-2_int8.litertlm",
    3812474880L,
    "91157398dae0dec0cda80f029c0cf0ce4b667589c9506f18d1daaf132523d57a",
    3817,
  );

  val displayName: String get() = repo.substringAfter("/")
}
