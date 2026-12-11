package app.absentmotion.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.annotation.RawRes
import app.absentmotion.R
import java.util.concurrent.ConcurrentHashMap

enum class SoundFx(val id: String, @RawRes val resId: Int) {
    Click("click", R.raw.sfx_click),
    Process("process", R.raw.sfx_process),
    Done("done", R.raw.sfx_done),
    ;

    companion object {
        fun of(id: String?): SoundFx? = entries.firstOrNull { it.id == id }
    }
}

object SoundFxManager {
    @Volatile
    var enabled: Boolean = true

    private var pool: SoundPool? = null
    private val loadedIds = ConcurrentHashMap<SoundFx, Int>()
    private val readyIds = ConcurrentHashMap<Int, Boolean>()

    @Synchronized
    fun init(context: Context) {
        if (pool != null) return
        val appContext = context.applicationContext
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val sp = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(attrs)
            .build()
        sp.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) readyIds[sampleId] = true
        }
        SoundFx.entries.forEach { fx ->
            runCatching { sp.load(appContext, fx.resId, 1) }
                .onSuccess { id -> if (id > 0) loadedIds[fx] = id }
        }
        pool = sp
    }

    fun play(context: Context, fx: SoundFx, volume: Float = 0.7f) {
        if (!enabled) return
        if (pool == null) init(context)
        val sp = pool ?: return
        val soundId = loadedIds[fx] ?: return
        if (readyIds[soundId] != true) return
        sp.play(soundId, volume, volume, 1, 0, 1f)
    }

    fun playClick(context: Context) = play(context, SoundFx.Click, 0.55f)
    fun playProcess(context: Context) = play(context, SoundFx.Process, 0.65f)
    fun playDone(context: Context) = play(context, SoundFx.Done, 0.75f)

    @Synchronized
    fun release() {
        pool?.release()
        pool = null
        loadedIds.clear()
        readyIds.clear()
    }
}
