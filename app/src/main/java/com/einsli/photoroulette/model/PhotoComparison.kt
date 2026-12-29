package com.einsli.photoroulette.model

/** One winner per round, starting with the first photo. No media writes during voting. */
internal data class PhotoComparison(
    val ids: List<Long>,
    val winners: List<Long> = listOf(ids.first()),
    val spared: Set<Long> = emptySet(),
) {
    val leader get() = winners.last()
    val challenger get() = ids.getOrNull(winners.size)
    val ready get() = winners.size == ids.size
    val trash get() = if (ready) ids.filter { it != leader && it !in spared } else emptyList()

    fun choose(id: Long): PhotoComparison {
        require(!ready && (id == leader || id == challenger))
        return copy(winners = winners + id)
    }

    fun undo() = if (winners.size == 1) this else copy(winners = winners.dropLast(1), spared = emptySet())

    fun toggle(id: Long): PhotoComparison {
        require(ready && id in ids && id != leader)
        return copy(spared = if (id in spared) spared - id else spared + id)
    }
}
