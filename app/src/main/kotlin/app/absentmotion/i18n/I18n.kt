package app.absentmotion.i18n

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import java.util.Locale

enum class AppLanguage(val tag: String, val nativeName: String) {
    English("en", "English"),
    Indonesian("id", "Bahasa Indonesia"),
    Hindi("hi", "हिन्दी"),
    PortugueseBrazil("pt-BR", "Português (Brasil)"),
    Spanish("es", "Español"),
    Filipino("fil", "Filipino"),
    Vietnamese("vi", "Tiếng Việt"),
    Thai("th", "ไทย"),
    Malay("ms", "Bahasa Melayu"),
    Arabic("ar", "العربية"),
    Turkish("tr", "Türkçe"),
    Russian("ru", "Русский");

    companion object {
        fun fromTag(tag: String?): AppLanguage {
            if (tag.isNullOrBlank()) return English
            val normalized = tag.replace('_', '-')
            return entries.firstOrNull { it.tag.equals(normalized, ignoreCase = true) }
                ?: entries.firstOrNull { normalized.startsWith(it.tag.substringBefore('-'), ignoreCase = true) }
                ?: English
        }

        fun suggestedOrder(top: AppLanguage): List<AppLanguage> {
            val rest = entries.filter { it != top }
            return listOf(top) + rest
        }
    }
}

sealed interface UiText {
    val id: Int
    data class Resource(@StringRes override val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Plural(@PluralsRes override val id: Int, val count: Int, val args: List<Any> = emptyList()) : UiText
    data class Literal(val value: String) : UiText {
        override val id: Int get() = 0
    }

    fun resolve(context: Context): String = AppText.get(this, context)

    companion object {
        fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): UiText =
            Plural(id, count, args.toList())
    }
}

fun txt(@StringRes id: Int, vararg args: Any): UiText = UiText.Resource(id, args.toList())

object AppText {
    @Volatile
    private var appContext: Context? = null

    fun install(context: Context) {
        appContext = context.applicationContext
    }

    fun get(@StringRes id: Int, vararg args: Any): String = get(UiText.Resource(id, args.toList()))

    fun get(text: UiText, context: Context? = appContext): String {
        val ctx = context ?: appContext
        return when (text) {
            is UiText.Literal -> text.value
            is UiText.Resource -> {
                if (ctx == null) ""
                else {
                    val resolved = text.args.map { resolveArg(it, ctx) }.toTypedArray()
                    if (resolved.isEmpty()) ctx.getString(text.id)
                    else ctx.getString(text.id, *resolved)
                }
            }
            is UiText.Plural -> {
                if (ctx == null) ""
                else {
                    val resolved = text.args.map { resolveArg(it, ctx) }.toTypedArray()
                    if (resolved.isEmpty()) ctx.resources.getQuantityString(text.id, text.count)
                    else ctx.resources.getQuantityString(text.id, text.count, *resolved)
                }
            }
        }
    }

    private fun resolveArg(arg: Any?, context: Context): Any = when (arg) {
        null -> ""
        is UiText -> get(arg, context)
        is Iterable<*> -> arg.joinToString(" ") { resolveArg(it, context).toString() }
        else -> arg
    }
}

@Composable
fun UiText.text(): String {
    LocalConfiguration.current
    val context = LocalContext.current
    return AppText.get(this, context)
}

@Composable
fun Ltr(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)
}

fun currentLanguage(context: Context): AppLanguage {
    val manager = context.getSystemService(LocaleManager::class.java)
    val appLocales = manager?.applicationLocales
    val locale = if (appLocales != null && !appLocales.isEmpty) appLocales[0] else Locale.getDefault()
    return AppLanguage.fromTag(locale?.toLanguageTag())
}

fun applyLanguage(context: Context, language: AppLanguage) {
    val manager = context.getSystemService(LocaleManager::class.java)
    manager?.applicationLocales = LocaleList.forLanguageTags(language.tag)
}
