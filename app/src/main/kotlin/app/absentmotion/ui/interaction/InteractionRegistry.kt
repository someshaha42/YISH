package app.absentmotion.ui.interaction

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

object InteractionRegistry {
    private val cache = ConcurrentHashMap<String, InteractionConfig>()

    fun get(context: Context, id: String): InteractionConfig {
        cache[id]?.let { return it }
        val loaded = runCatching {
            context.assets.open("interactions/$id.json").bufferedReader().use { reader ->
                InteractionConfig.fromJson(reader.readText(), fallbackId = id)
            }
        }.getOrElse { InteractionConfig.defaultFor(id) }
        cache[id] = loaded
        return loaded
    }

    fun listIds(context: Context): List<String> = runCatching {
        context.assets.list("interactions")
            ?.filter { it.endsWith(".json") }
            ?.map { it.removeSuffix(".json") }
            ?.sorted()
            ?: emptyList()
    }.getOrDefault(emptyList())

    fun clearCache() {
        cache.clear()
    }
}
