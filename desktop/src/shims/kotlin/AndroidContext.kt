package android.content

/** Never used here: errors show their own English message, and what the shared code would ask of it is handed over instead. */
abstract class Context {
    abstract fun getString(id: Int, vararg args: Any): String
    val applicationInfo: ApplicationInfo get() = error("no Android here")
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = error("no Android here")
    companion object { const val MODE_PRIVATE = 0 }
}
class ApplicationInfo { val nativeLibraryDir = "" }

/** The part of it the shared code uses; kept in a file by [tv.ghostcable.desktop.LockedFile]. */
interface SharedPreferences {
    val all: Map<String, *>
    fun getString(key: String, default: String?): String?
    fun edit(): Editor
    interface Editor { fun putString(key: String, value: String?): Editor; fun remove(key: String): Editor; fun commit(): Boolean }
}
