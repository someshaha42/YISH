package app.absentmotion.ui.interaction

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

object MotionCatalogLoader {
    private val transitionCache = ConcurrentHashMap<String, TransitionMotionConfig>()
    private val animationCache = ConcurrentHashMap<String, AnimationPresetConfig>()

    fun loadTransition(context: Context, id: String): TransitionMotionConfig? {
        transitionCache[id]?.let { return it }
        val loaded = runCatching {
            context.assets.open("transitions/$id.json").bufferedReader().use { reader ->
                TransitionMotionConfig.fromJson(reader.readText(), fallbackId = id)
            }
        }.getOrNull() ?: return null
        transitionCache[id] = loaded
        return loaded
    }

    fun loadAnimation(context: Context, id: String): AnimationPresetConfig? {
        animationCache[id]?.let { return it }
        val loaded = runCatching {
            context.assets.open("animations/$id.json").bufferedReader().use { reader ->
                AnimationPresetConfig.fromJson(reader.readText(), fallbackId = id)
            }
        }.getOrNull() ?: return null
        animationCache[id] = loaded
        return loaded
    }

    fun listTransitionIds(context: Context): List<String> = runCatching {
        context.assets.list("transitions")
            ?.filter { it.endsWith(".json") }
            ?.map { it.removeSuffix(".json") }
            ?.sorted()
            ?: emptyList()
    }.getOrDefault(emptyList())

    fun listAnimationIds(context: Context): List<String> = runCatching {
        context.assets.list("animations")
            ?.filter { it.endsWith(".json") }
            ?.map { it.removeSuffix(".json") }
            ?.sorted()
            ?: emptyList()
    }.getOrDefault(emptyList())

    fun clearCache() {
        transitionCache.clear()
        animationCache.clear()
    }
}
