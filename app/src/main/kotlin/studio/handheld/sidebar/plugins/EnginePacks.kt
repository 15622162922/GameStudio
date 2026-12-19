package studio.handheld.sidebar.plugins

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

/** Optional native data is allowlisted file-by-file by the signed base APK.
 * This is never a general-purpose native plugin loader. No dex or paths from the ZIP. */
class EnginePacks(private val context: Context) {
    private val catalog = context.assets.open("engine-catalog.json").bufferedReader().use { JSONObject(it.readText()) }
    private val root = File(context.noBackupFilesDir, "official-engines").apply { mkdirs() }

    companion object {
        // A boot-time inference check must share the install lock and hash cache
        // without constructing PackageRuntime and starting unrelated hardware polls.
        private var shared: EnginePacks? = null
        @JvmStatic @Synchronized fun get(context: Context): EnginePacks =
            shared ?: EnginePacks(context.applicationContext).also { shared = it }
        const val VISUAL = "official.enhancement"
        val legacyIds = setOf("official.framegen","official.npu")
        fun owner(key:String) = if(key in setOf("framegen","npu","upscale"))VISUAL else null
        fun key(cap:String):String? {
            val key=cap.substringAfter('/',"")
            val id=cap.substringBefore('/')
            return key.takeIf { owner(it)!=null && (id==VISUAL || id=="official.core" || (id in legacyIds && id=="official.$it")) }
        }
        private fun sha() = MessageDigest.getInstance("SHA-256")
        private fun hex(bytes:ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    }

    fun known(id:String) = id==VISUAL && catalog.has(id)
    private fun spec(id:String) = catalog.getJSONObject(id)
    private fun files(id:String) = spec(id).getJSONObject("files")
    private fun directory(id:String):File {
        require(known(id))
        return File(root,id)
    }
    fun visualStamp():String = stamp(VISUAL)
    fun hasLegacy()=legacyIds.any{ File(root,it+"/.verified").isFile }
    fun installed(id:String):Boolean {
        val dir=directory(id)
        return dir.isDirectory && File(dir,".verified").readTextOrNull()==stamp(id)
    }
    private fun File.readTextOrNull()=runCatching { readText() }.getOrNull()
    private fun stamp(id:String) = hex(sha().digest(files(id).toString().toByteArray()))
    fun packages(enabled:(String)->Boolean) = listOf(VISUAL).filter(::installed).map { id ->
        PluginPackage(spec(id).getJSONObject("manifest"),null,enabled(id))
    }

    // Runs on IO. Publish only after the last entry has been checked.
    @Synchronized fun install(id:String, stream:InputStream) {
        val dest=directory(id)
        val expected=files(id)
        val remaining=expected.keys().asSequence().toMutableSet()
        val stage=File(root,"stage-"+UUID.randomUUID())
        check(stage.mkdir())
        try {
            val buf=ByteArray(65536)
            ZipInputStream(stream.buffered()).use { zip ->
                while(true) {
                    val entry=zip.nextEntry ?: break
                    val name=entry.name
                    require(!entry.isDirectory && remaining.remove(name)) { "引擎文件不匹配" }
                    val row=expected.getJSONArray(name)
                    val target=File(stage,name)
                    target.parentFile!!.mkdirs()
                    val digest=sha()
                    var size=0L
                    target.outputStream().buffered().use { out ->
                        check(target.setReadOnly())
                        while(true) {
                            val n=zip.read(buf)
                            if(n<0) break
                            size+=n
                            require(size<=row.getLong(0)) { "引擎文件大小异常" }
                            digest.update(buf,0,n)
                            out.write(buf,0,n)
                        }
                    }
                    require(size==row.getLong(0) && hex(digest.digest())==row.getString(1)) { "官方包校验失败 · 请使用配套版本" }
                }
            }
            require(remaining.isEmpty()) { "引擎文件不完整" }
            if(installed(id)) return
            File(stage,".verified").writeText(stamp(id))
            // A different catalog belongs to a previous APK. Never run or mix its libraries.
            val old=File(root,"old-"+UUID.randomUUID())
            if(dest.exists()) Files.move(dest.toPath(),old.toPath())
            try { Files.move(stage.toPath(),dest.toPath()) }
            catch(e:Exception) { if(old.exists()) Files.move(old.toPath(),dest.toPath()); throw e }
            old.deleteRecursively()
        } finally { stage.deleteRecursively() }
    }

    private val verified = mutableSetOf<String>()
    // Before the first native use after each process start, check the installed files again.
    @Synchronized fun checkedDirectory(id:String):File {
        check(installed(id)) { "请先导入对应的官方插件" }
        val dir=directory(id)
        if(id !in verified) {
            val expected=files(id)
            val buf=ByteArray(65536)
            val allowed=expected.keys().asSequence().toSet()
            check(dir.walkTopDown().filter { it.isFile }.all {
                it.relativeTo(dir).invariantSeparatorsPath in allowed || it==File(dir,".verified") ||
                    (it.parentFile==dir && it.extension=="tsv")
            })
            for(name in allowed) {
                val f=File(dir,name)
                val row=expected.getJSONArray(name)
                val digest=sha()
                check(f.length()==row.getLong(0)) { "文件长度异常 $name" }
                check(f.canonicalFile==File(dir.canonicalFile,name) &&
                    android.system.OsConstants.S_ISREG(android.system.Os.lstat(f.path).st_mode)) { "异常引擎路径 $name" }
                f.inputStream().use { input ->
                    while(true) {
                        val n=input.read(buf)
                        if(n<0)break
                        digest.update(buf,0,n)
                    }
                }
                check(hex(digest.digest())==row.getString(1)) { "本地引擎校验失败" }
            }
            verified.add(id)
        }
        return dir
    }

    @Synchronized fun remove(id:String) {
        verified.remove(id)
        check(directory(id).deleteRecursively()) { "移除失败，请重试" }
    }
}
