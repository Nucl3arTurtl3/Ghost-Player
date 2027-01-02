package org.imdtv.iptvtv.data.db

import org.imdtv.iptvtv.data.model.Kind

/** The few database rows the shared code names, without the database. */
enum class NameRuleType { BUILTIN, FIND_REPLACE, REGEX }
data class NameRuleEntity(val type: NameRuleType, val pattern: String, val replacement: String? = null, val enabled: Boolean = true, val order: Int = 0)
data class ProgressEntity(val kind: Kind, val itemId: Long, val episode: String, val updatedAt: Long)
enum class ProviderType { XTREAM, M3U }
data class ProviderEntity(val id: Long, val type: ProviderType, val url: String, val backupUrl: String)
data class PickRow(val id: Long, val name: String, val year: Int?, val rating: Double?, val genre: String?, val category: String, val seconds: Int?)
