package app.gamenative.enums

import timber.log.Timber

enum class Language {
    english,
    german,
    french,
    italian,
    koreana,
    spanish,
    schinese,
    sc_schinese,
    tchinese,
    russian,
    japanese,
    polish,
    brazilian,
    latam,
    vietnamese,
    portuguese,
    danish,
    dutch,
    swedish,
    norwegian,
    finnish,
    turkish,
    thai,
    czech,
    arabic,
    bulgarian,
    greek,
    hungarian,
    indonesian,
    romanian,
    ukrainian,
    unknown,
    ;

    companion object {
        fun from(keyValue: String?): Language {
            val key = keyValue?.lowercase()
            return entries.firstOrNull { it.name == key } ?: run {
                if (keyValue != null) {
                    Timber.e("Could not find proper Language from $keyValue")
                }
                unknown
            }
        }
    }
}
