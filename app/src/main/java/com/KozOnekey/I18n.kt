package com.KozOnekey

import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * 包装原始 Context 并重写资源配置，既能提供目标语言的 Resources / Assets，
 * 又能保持 ContextWrapper 继承链条，避免 Compose 的 findOwner 无法找到 ActivityResultRegistryOwner。
 */
class LocalizedContextWrapper(
    base: Context,
    private val configContext: Context
) : ContextWrapper(base) {
    override fun getResources(): Resources = configContext.resources
    override fun getAssets(): AssetManager = configContext.assets
}

object I18n {
    const val LANG_SYSTEM = "system"
    const val LANG_ZH = "zh"
    const val LANG_KO = "ko"

    fun getLocale(langTag: String): Locale? = when (langTag) {
        LANG_ZH -> Locale.SIMPLIFIED_CHINESE
        LANG_KO -> Locale.KOREAN
        else -> null
    }

    fun applyLocaleContext(base: Context, langTag: String): Context {
        val targetLocale = getLocale(langTag) ?: return base
        val config = Configuration(base.resources.configuration)
        config.setLocale(targetLocale)
        val configContext = base.createConfigurationContext(config)
        return LocalizedContextWrapper(base, configContext)
    }

    fun updateAppLocale(context: Context, langTag: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(Context.LOCALE_SERVICE) as? LocaleManager
            if (localeManager != null) {
                val localeList = when (langTag) {
                    LANG_ZH -> LocaleList.forLanguageTags("zh-CN")
                    LANG_KO -> LocaleList.forLanguageTags("ko")
                    else -> LocaleList.getEmptyLocaleList()
                }
                try {
                    localeManager.applicationLocales = localeList
                } catch (_: Throwable) {
                }
            }
        }
    }
}

