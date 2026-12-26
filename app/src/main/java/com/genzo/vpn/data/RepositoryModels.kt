package com.genzo.vpn.data

data class ImportResult(
    val count: Int,
    val errors: List<String> = emptyList(),
)

data class SourceUpdateResult(
    val sourceId: String,
    val name: String,
    val success: Boolean,
    val profileCount: Int = 0,
    val error: String? = null,
)

data class RoutingUpdateResult(
    val added: Int,
    val removed: Int,
    val unchanged: Int,
    val invalid: Int,
)

object SourceTypes {
    const val GITHUB_REPO = "GITHUB_REPO"
    const val RAW = "RAW"
    const val SUBSCRIPTION = "SUBSCRIPTION"
    const val TEXT = "TEXT"
    const val MANUAL = "MANUAL"

    fun validate(type: String) {
        require(type in setOf(GITHUB_REPO, RAW, SUBSCRIPTION, TEXT)) { "Неизвестный тип источника" }
    }
}
