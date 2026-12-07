package io.github.johnrocky.hfmodels.samples.look

/**
 * The models this sample can load, chosen with `--es model <id>` (default: MiniCPM-V-4.7-1B). Each one is pinned to
 * a Hub commit and loaded with the descriptor in assets, generated from samples/look/specs (or catalog/specs) by
 * tools/hfmodels_descriptor.py.
 */
data class LookModel(
    val id: String,
    val repo: String,
    val revision: String,
    val descriptorAsset: String,
    /** Null: choose by the phone's memory ([Variants]). */
    val variant: String?,
)

object LookModels {
    val MINICPM = LookModel("minicpm-v-4.7-1b", Looker.REPO, Looker.REVISION, Looker.DESCRIPTOR_ASSET, null)

    /**
     * LFM2.5-VL: the int4 file for LiteRT-LM 0.20 with the vision graphs that see the whole picture
     * (`_int4_fixB_v0200`). Build the app with `-PlitertlmVersion=0.20.1 -PskipKotlinMetadataCheck=true` for these.
     */
    val ALL = listOf(
        MINICPM,
        LookModel("lfm2.5-vl-450m", "litert-community/LFM2.5-VL-450M", "a3c3661481e8c67d5ad62fcc77cf409ebd84c91c", "lfm2.5-vl-450m.hfmodels.json", "int4_fixB_v0200"),
        LookModel("lfm2.5-vl-1.6b", "litert-community/LFM2.5-VL-1.6B", "0397c599e431e6665339a911cc7d7619b4c4febd", "lfm2.5-vl-1.6b.hfmodels.json", "int4_fixB_v0200"),
        LookModel("lfm2.5-vl-3b", "litert-community/LFM2.5-VL-3B", "266409286d3307f307c3431cc04636ed2ae67766", "lfm2.5-vl-3b.hfmodels.json", "int4_fixB_v0200"),
    )

    fun byId(id: String?): LookModel = ALL.firstOrNull { it.id == id } ?: MINICPM
}
