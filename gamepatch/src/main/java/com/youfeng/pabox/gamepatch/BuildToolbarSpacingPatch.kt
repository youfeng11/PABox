package com.youfeng.pabox.gamepatch

import com.youfeng.pabox.gamepatch.GameBinaryPatch.Edit

/** Fits the build toolbar beside the actual right-hand buttons without an empty button slot. */
internal object BuildToolbarSpacingPatch {
    // The Jailhouse 1.02: code at 0x12b5d10, following BuildMenuBoundsPatch.
    private val layout = hex(
        "f3 0f 5c 25 94 a2 21 00 " +             // Available width = window - s_specialButtonsW.
        "e9 8a 89 4d ff " +                      // Replace the original 75% limit; keep native sizing.
        // The right-hand area is measured during rendering. Reflow only if the build bar exceeds it.
        "48 8b 05 14 e3 2c 00 " +                // g_windowManager.
        "66 0f ef c0 f3 0f 2a 40 20 " +          // Window width.
        "f3 0f 5c 05 77 a2 21 00 " +             // Subtract the current reserved area.
        "0f 2e 43 14 73 08 " +                   // Skip layout when the toolbar already fits.
        "48 89 df e8 2d 88 4d ff " +             // ResizeToFit(this), retaining native hit testing.
        "8b 83 c0 00 00 00 " +                   // Replay the displaced mode load.
        "e9 e2 f1 4e ff " +                      // Resume Render.
        // RenderCrisisButtons advances its cursor after the final icon too. Exclude that unused
        // slot from s_specialButtonsW so it neither wastes space nor masks the last build button.
        "f3 0f 5c 85 e0 fe ff ff " +             // Replay window width - final cursor.
        "f3 0f 10 8d dc fe ff ff " +             // Scaled 40px crisis icon size.
        "f3 0f 59 0d 09 00 00 00 " +             // One stride = icon size * (40 + 15) / 40.
        "f3 0f 5c c1 " +                         // Remove the empty stride from the reserved width.
        "e9 3d 2e 4e ff " +                      // Resume bounds publication.
        "00 00 b0 3f"                            // 1.375f.
    )

    val edits = listOf(
        // Extend the executable PT_LOAD to cover the toolbar patches and Steam interface guards in its existing padding.
        Edit(
            0xd0,
            hex("d05ceb0000000000 d05ceb0000000000"),
            hex("0062eb0000000000 0062eb0000000000")
        ),
        Edit(0x38e69f, hex("f3 0f 59 25 e1 48 89 00"), hex("e9 6c 76 b2 00 90 90 90")),
        Edit(0x3a4f2a, hex("8b 83 c0 00 00 00"), hex("e9 ee 0d b1 00 90")),
        Edit(0x398ba4, hex("f3 0f 5c 85 e0 fe ff ff"), hex("e9 a5 d1 b1 00 90 90 90")),
        Edit(0xeb5d10, ByteArray(layout.size), layout)
    )
}
