package org.imdtv.iptvtv.data.saved

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import org.imdtv.iptvtv.data.backup.GoogleDrive
import java.io.IOException
import java.io.InputStream

/** A recording or download in the user's Google Drive: "gdrive://id/size/name", in the place of a file's path. The size is there without asking. */
data class DriveFile(val id: String, val size: Long, val name: String) {
    override fun toString() = "$PREFIX$id/$size/${Uri.encode(name)}"
    companion object {
        const val PREFIX = "gdrive://"
        fun of(location: String?): DriveFile? {
            val p = location?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.split('/', limit = 3)?.takeIf { it.size == 3 } ?: return null
            return DriveFile(p[0], p[1].toLongOrNull() ?: return null, Uri.decode(p[2]))
        }
    }
}

/** Plays a [DriveFile]: reads from any offset, so seeking works. */
@OptIn(UnstableApi::class)
class DriveDataSource(private val drive: GoogleDrive?) : BaseDataSource(true) {
    private var answer: Response? = null
    private var body: InputStream? = null
    private var uri: Uri? = null
    private var left = 0L

    override fun open(dataSpec: DataSpec): Long {
        val f = DriveFile.of(dataSpec.uri.toString()) ?: throw IOException("Not a Google Drive file")
        transferInitializing(dataSpec)
        if (dataSpec.position > f.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        left = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else f.size - dataSpec.position
        if (left > 0) answer = runBlocking { (drive ?: throw IOException("No Google Drive in this build")).open(f.id, dataSpec.position) }.also { body = it.body!!.byteStream() }
        uri = dataSpec.uri
        transferStarted(dataSpec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val n = body!!.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (n < 0) throw IOException("Google Drive stopped sending")
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri
    override fun close() {
        runCatching { answer?.close() }; answer = null; body = null
        if (uri != null) { uri = null; transferEnded() }
    }
}
