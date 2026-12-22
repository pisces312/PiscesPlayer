package com.pisces312.piscesplayer.data.preferences

enum class HuggingFaceEndpoint(val storageKey: String, val baseUrl: String) {
    OFFICIAL("official", "https://huggingface.co"),
    HF_MIRROR("hf_mirror", "https://hf-mirror.com");

    companion object {
        fun fromStorageKey(value: String?): HuggingFaceEndpoint =
            entries.firstOrNull { it.storageKey == value } ?: OFFICIAL
    }
}
