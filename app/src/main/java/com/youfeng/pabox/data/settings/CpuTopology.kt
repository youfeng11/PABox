package com.youfeng.pabox.data.settings

import java.io.File

/** A zero preference means automatic. A full mask is an explicit user choice. */
internal class CpuTopology(capacities: Map<Int, Int>) {
    val cores = capacities.keys.filter { it in 0..62 }.sorted()
    val all = cores.fold(0L) { mask, cpu -> mask or (1L shl cpu) }
    private val tiers = cores.groupBy { capacities.getValue(it) }.toSortedMap()
    private val known = tiers.size > 1 && tiers.firstKey() > 0
    private val fastest = if (known) tiers.getValue(tiers.lastKey()) else emptyList()
    val gameMain = if (known) mask(fastest) else all

    // Keep the middle cluster available to Chromium. On a little+big chip
    // leave at least one big core for it instead of confining it to little CPUs.
    val steamBackground = when {
        !known -> all
        tiers.size >= 3 || tiers.firstKey() * 2 >= tiers.lastKey() -> all xor gameMain
        else -> all xor mask(fastest.takeLast(fastest.size / 2))
    }

    private fun mask(ids: List<Int>) = ids.fold(0L) { bits, cpu -> bits or (1L shl cpu) }
    fun custom(value: Long) = if (value > 0) value and all else 0L
    fun label(value: Long) = cores.filter { value and (1L shl it) != 0L }.joinToString(", ")

    companion object {
        val device by lazy {
            val root = File("/sys/devices/system/cpu")
            val ids = root.list().orEmpty().mapNotNull { name ->
                name.takeIf { it.startsWith("cpu") }?.drop(3)?.toIntOrNull()
            }.ifEmpty { (0 until Runtime.getRuntime().availableProcessors()).toList() }
            CpuTopology(ids.associateWith { cpu ->
                runCatching { File(root, "cpu$cpu/cpu_capacity").readText().trim().toInt() }.getOrDefault(0)
            })
        }
    }
}
