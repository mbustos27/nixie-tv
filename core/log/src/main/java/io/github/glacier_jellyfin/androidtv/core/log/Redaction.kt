package io.github.glacier_jellyfin.androidtv.core.log

/**
 * Removes secrets from log text before it is stored: access tokens in URLs
 * (`api_key=`, `ApiKey=`), Jellyfin's `Authorization: MediaBrowser … Token="…"`
 * header, bearer tokens, passwords and Quick Connect secrets.
 */
object Redaction {

    private const val HIDDEN = "<hidden>"

    private val KEY_VALUE = Regex(
        """(?i)\b(api_?key|access_?token|token|x-emby-token|x-mediabrowser-token|secret|password|pw)\b("?\s*[=:]\s*"?)([^"&\s,;]+)""",
    )

    private val BEARER = Regex("""(?i)\b(bearer\s+)\S+""")

    // Nixie (TV 1.1, F): Silo's `st`, the signed reference that alone opens a play session's stream and sidecars, as a
    // URL's query key (a bare "st" in other text is left alone)
    private val SILO_ST = Regex("""([?&]st=)[^&\s"'#]+""")

    fun apply(text: String): String = text.replace(KEY_VALUE) { "${it.groupValues[1]}${it.groupValues[2]}$HIDDEN" }
        .replace(BEARER) { "${it.groupValues[1]}$HIDDEN" }
        .replace(SILO_ST) { "${it.groupValues[1]}$HIDDEN" } // Nixie (TV 1.1, F)
}
