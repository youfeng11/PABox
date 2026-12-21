package com.youfeng.pabox.diagnostics

/** Keep the useful parts of Box64's signal output without private paths or raw stack memory. */
internal object NativeCrash {
    private val ansi = Regex("""\u001b\[[0-9;]*m""")
    private val load = Regex("""\[BOX64]\s+(Using emulated|Using native\(wrapped\)|Looking for|BOX64 trying to Preload)\s+(.+)""")
    private val library = Regex("""(?:^|/)([A-Za-z0-9_.+-]+\.so(?:\.\d+)*|PrisonArchitect\.x86_64)(?=$|[\s:)])""")
    private val frame = Regex("""(NativeBT|EmulatedBT):\s*(.*?)(?:\s*\[)?(0x[0-9a-fA-F]+)]?\s*$""")
    private val signal = Regex("""(SIGSEGV|SIGBUS|SIGILL|SIGABRT|SIGFPE)\s+@(0x[0-9a-fA-F]+|\(nil\))""")
    private val guest = Regex("""x64pc=(0x[0-9a-fA-F]+|\(nil\))""")
    private val fault = Regex("""for accessing (0x[0-9a-fA-F]+|\(nil\))""")
    private val code = Regex("""\(code=(-?\d+)""")
    private val registers = Regex("""^\s*(?:R(?:[ABCD]X|[SD]I|[SB]P|\d{1,2})[+-]?(?:0x[0-9a-fA-F]+)?|[CDEFGS]S):0x""")
    private val module = Regex("""[a-zA-Z0-9_.+-]{1,120}""")
    private val symbol = Regex("""[a-zA-Z0-9_.$+@:-]{1,180}""")

    fun moduleName(path: String): String =
        path.substringAfterLast('/').takeIf { module.matches(it) && !SessionLogs.sensitive.containsMatchIn(it) } ?: "?"

    fun symbolName(value: String): String =
        value.takeIf { symbol.matches(it) && !SessionLogs.sensitive.containsMatchIn(it) } ?: "?"

    // Keep ELF identities only on strictly structured, path-free monitor records.
    private val traceModule = Regex(
        """PABOX_TRACE (?:pc|lr|frame_\d+) module=[A-Za-z0-9_.+\[\]-]{1,100} file_offset=0x[0-9a-f]{1,16} build_id=[0-9a-f]{2,128}"""
    )

    fun format(raw: String): String? {
        if (traceModule.matches(raw) && !SessionLogs.sensitive.containsMatchIn(raw)) return raw
        if ("Using emulated" in raw || "Using native(wrapped)" in raw || "Looking for" in raw || "trying to Preload" in raw) {
            load.find(ansi.replace(raw, ""))?.let { match ->
                val names = library.findAll(match.groupValues[2]).map { moduleName(it.groupValues[1]) }.toList()
                if (names.isNotEmpty()) return "Box64 ${match.groupValues[1]} ${names.joinToString()}"
            }
        }
        if ("NativeBT:" !in raw && "EmulatedBT:" !in raw && "SIG" !in raw) {
            return if (registers.containsMatchIn(raw)) "[registers omitted]" else null
        }
        val line = ansi.replace(raw, "")
        signal.find(line)?.let { match ->
            fun address(pattern: Regex) = pattern.find(line)?.groupValues?.get(1)?.replace("(nil)", "0x0") ?: "?"
            return "Box64 " + match.groupValues[1] + " pc=" + match.groupValues[2].replace("(nil)", "0x0") +
                " x64pc=" + address(guest) + " fault=" + address(fault) + " code=" + address(code)
        }
        if ("NativeBT:" !in line && "EmulatedBT:" !in line) return null
        val match = frame.find(line) ?: return "[unresolved stack frame]"
        val (kind, location, pc) = match.destructured
        val image = moduleName(location.substringBefore('(').trim())
        val function = location.substringAfter('(', "").substringBeforeLast(')')
        val detail = if (function.isBlank()) "" else "(" + symbolName(function) + ")"
        return "$kind $image$detail pc=$pc"
    }
}
