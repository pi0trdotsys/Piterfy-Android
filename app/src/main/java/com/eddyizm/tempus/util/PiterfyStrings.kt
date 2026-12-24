package com.eddyizm.tempus.util

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import com.eddyizm.tempus.App

/**
 * Napisy z zasobów tam, gdzie nie ma kontekstu ekranu (usługi, zapytania do serwera). Przed Androidem 13 język wybrany w ustawieniach
 * aplikacji dotyczy tylko ekranów, więc kontekst aplikacji dostaje go tutaj.
 */
object PiterfyStrings {
    @JvmStatic fun get(@StringRes id: Int, vararg args: Any?): String = context().getString(id, *args)
    @JvmStatic fun quantity(@PluralsRes id: Int, count: Int): String = context().resources.getQuantityString(id, count, count)

    private fun context(): Context {
        val base = App.getContext()
        if (Build.VERSION.SDK_INT >= 33) return base
        val chosen = AppCompatDelegate.getApplicationLocales()
        if (chosen.isEmpty) return base
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList.forLanguageTags(chosen.toLanguageTags()))
        return base.createConfigurationContext(config)
    }
}
