package com.gursoft.vidcat

/**
 * Turkish when the device language is Turkish, English otherwise.
 * Strings are written in place as t("Türkçe", "English") so the two never drift apart.
 */
object I18n {
    var turkish: Boolean = false
}

fun t(tr: String, en: String): String = if (I18n.turkish) tr else en
