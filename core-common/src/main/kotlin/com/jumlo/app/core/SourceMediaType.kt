package com.jumlo.app.core

import java.util.Locale

/** Resolve generic SAF content types from small file signatures, not from filename alone.
 * No network access, full-file decoding or unbounded allocations.
 */
object SourceMediaType {
    private val generic = setOf("", "application/octet-stream", "binary/octet-stream", "application/unknown")
    private val heicBrands = setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1")
    private val avifBrands = setOf("avif", "avis")
    private val mp4Brands = setOf("isom", "iso2", "mp41", "mp42", "avc1", "dash", "m4a ", "m4v ")

    fun resolve(declared: String?, name: String, header: ByteArray): String {
        val supplied=declared?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (supplied !in generic) return supplied
        fun prefix(vararg bytes: Int): Boolean = header.size >= bytes.size &&
            bytes.indices.all { index -> (header[index].toInt() and 0xff)==bytes[index] }
        fun ascii(offset: Int, word: String): Boolean = header.size >= offset + word.length &&
            word.indices.all { index -> header[offset+index].toInt()==word[index].code }
        val brand = if (header.size >= 12 && ascii(4,"ftyp"))
            String(header,8,4,Charsets.ISO_8859_1).lowercase(Locale.ROOT) else ""
        return when {
            prefix(0x25,0x50,0x44,0x46,0x2d) -> "application/pdf"
            prefix(0x89,0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a) -> "image/png"
            prefix(0xff,0xd8,0xff) -> "image/jpeg"
            ascii(0,"GIF87a") || ascii(0,"GIF89a") -> "image/gif"
            ascii(0,"RIFF") && ascii(8,"WEBP") -> "image/webp"
            ascii(0,"RIFF") && ascii(8,"WAVE") -> "audio/wav"
            prefix(0x52,0x61,0x72,0x21,0x1a,0x07) -> "application/vnd.rar"
            prefix(0x37,0x7a,0xbc,0xaf,0x27,0x1c) -> "application/x-7z-compressed"
            prefix(0x1f,0x8b,0x08) -> "application/gzip"
            prefix(0x1a,0x45,0xdf,0xa3) -> if(name.endsWith(".webm",ignoreCase=true)) "video/webm" else "video/x-matroska"
            ascii(0,"OggS") -> "audio/ogg"
            ascii(0,"fLaC") -> "audio/flac"
            prefix(0x50,0x4b,0x03,0x04) || prefix(0x50,0x4b,0x05,0x06) || prefix(0x50,0x4b,0x07,0x08) -> when {
                name.endsWith(".docx", ignoreCase = true) -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                name.endsWith(".xlsx", ignoreCase = true) -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                name.endsWith(".pptx", ignoreCase = true) -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                name.endsWith(".epub", ignoreCase = true) -> "application/epub+zip"
                else -> "application/zip"
            }
            brand in heicBrands -> "image/heic"
            brand in avifBrands -> "image/avif"
            brand in mp4Brands ->
                if(name.endsWith(".m4a",ignoreCase=true) || brand=="m4a ") "audio/mp4" else "video/mp4"
            prefix(0x49,0x44,0x33) || (header.size >= 2 && (header[0].toInt() and 0xff) == 0xff && ((header[1].toInt() and 0xe0) == 0xe0)) -> "audio/mpeg"
            else -> "application/octet-stream"
        }
    }
}
