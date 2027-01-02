package org.imdtv.iptvtv.data.files

data class SharedFile(val name: String, val uri: android.net.Uri, val volume: String, val size: Long, val modified: Long = 0)
