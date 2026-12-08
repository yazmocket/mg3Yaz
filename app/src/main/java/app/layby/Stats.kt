package app.layby

import android.content.Context

/** Layby's usage statistics are switched off in CockpitYaz: nothing is ever sent. Kept as no-ops for old calls. */
object Stats {
    fun isOn(@Suppress("UNUSED_PARAMETER") c: Context) = false
    fun track(@Suppress("UNUSED_PARAMETER") c: Context, @Suppress("UNUSED_PARAMETER") event: String, @Suppress("UNUSED_PARAMETER") props: Map<String, Any?> = emptyMap()) {}
    fun flush(@Suppress("UNUSED_PARAMETER") c: Context) {}
    fun serviceName(url: String): String = Sites.catalogName(url) ?: "custom"
}
