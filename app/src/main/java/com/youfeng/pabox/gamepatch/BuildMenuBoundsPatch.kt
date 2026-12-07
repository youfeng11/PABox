package com.youfeng.pabox.gamepatch

import com.youfeng.pabox.gamepatch.GameBinaryPatch.Edit

/** Keeps the expanded build menus above the bottom toolbar and within the window. */
internal object BuildMenuBoundsPatch {
    // Clamp the total submenu height before the game lays out the list and scrollbars.
    private val heightClamp = hex(
        "f3 0f 10 05 3c a4 d6 ff " +    // UiScale(20) holds space for the toolbar gap and top margin.
        "e8 d3 e9 48 ff " +
        "66 0f ef c9 f3 0f 2a 0d cf a2 21 00 " + // Convert BuildToolbar::s_topLevelY to float.
        "f3 0f 5c c8 f3 0f 2c c1 " +    // Height limit = toolbar top - scaled margin.
        "85 c0 7e 07 " +                // Wait for the toolbar position to be available.
        "41 39 c4 44 0f 4f e0 " +       // Cap the menu height in r12d.
        "66 0f ef c0 48 8b 03 " +       // Replay displaced instructions.
        "e9 2f 8f 4d ff"                // Resume the game's original layout.
    )

    val edits = listOf(
        // Extend the executable PT_LOAD into its padding to include the patch code.
        Edit(
            0xd0,
            hex("d05ceb0000000000 d05ceb0000000000"),
            hex("085deb0000000000 085deb0000000000")
        ),
        // BuildToolbar::ResizeToFit, on the shared submenu path before it sizes the scrollable canvas.
        Edit(0x38ec30, hex("66 0f ef c0 48 8b 03"), hex("e9 9b 70 b2 00 66 90")),
        Edit(0xeb5cd0, ByteArray(heightClamp.size), heightClamp)
    )
}
