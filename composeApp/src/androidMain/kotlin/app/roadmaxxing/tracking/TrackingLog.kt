package app.roadmaxxing.tracking

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small rolling text log of tracking events, for field debugging without a computer attached.
 *
 * Read with: `adb exec-out run-as app.roadmaxxing cat files/tracking-log.txt`
 *
 * PRIVACY: never write coordinates (or anything derived from them) here. Counts, states and reasons only.
 */
object TrackingLog {
    private const val FILE_NAME = "tracking-log.txt"
    private const val MAX_BYTES = 500_000L
    private const val TAG = "RmxLog"

    private val lock = Any()
    private var file: File? = null
    private val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun init(context: Context) {
        synchronized(lock) {
            if (file == null) file = File(context.applicationContext.filesDir, FILE_NAME)
        }
    }

    fun log(event: String) {
        synchronized(lock) {
            val f = file ?: return
            runCatching {
                if (f.length() > MAX_BYTES) {
                    val old = File(f.parentFile, "$FILE_NAME.1")
                    old.delete()
                    f.renameTo(old)
                }
                f.appendText("${format.format(Date())}  $event\n")
            }.onFailure { Log.w(TAG, "log write failed", it) }
        }
    }
}
