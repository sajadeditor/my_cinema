package com.cinelan.tv.data

data class SubtitleItem(
    val id: Int,
    val fileName: String,
    val language: String,
    val encoding: String,
    val source: String
)

data class SubSearchResult(
    val fileId: Int,
    val fileName: String,
    val release: String,
    val downloadCount: Int,
    val hashMatch: Boolean
)

data class CollectionItem(
    val id: Int,
    val name: String,
    val movieCount: Int = 0
)

data class SourceItem(
    val id: Int,
    val name: String,
    val path: String,
    val sourceType: String
)

data class MovieItem(
    val id: Int,
    val title: String,
    val originalTitle: String,
    val year: Int?,
    val rating: String,
    val duration: String,
    val genres: String,
    val overview: String,
    val quality: String,
    val folderPath: String,
    val videoFile: String,
    val filePath: String,
    val sourceType: String,   // "pc", "hdd", or "tv_usb"
    val sourceName: String,
    val hasPersianSub: Boolean,
    val favorite: Boolean,
    val watchLater: Boolean,
    val watched: Boolean,
    val progress: Int,
    val available: Boolean,
    val subtitles: List<SubtitleItem>,
    val collectionIds: List<Int> = emptyList(),
    val mediaType: String = "movie",
    val seriesName: String = "",
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val customCategory: String = ""
)
