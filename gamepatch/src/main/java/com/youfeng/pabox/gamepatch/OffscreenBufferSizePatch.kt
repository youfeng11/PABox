package com.youfeng.pabox.gamepatch

import com.youfeng.pabox.gamepatch.GameBinaryPatch.Edit

/** Keep power-of-two render targets at the size used by their viewport. */
internal object OffscreenBufferSizePatch {
    // The Jailhouse 1.02, OffscreenBuffer::MakeSafeSize, after the GL_MAX_TEXTURE_SIZE check.
    // Halving a limit of 16383 gives 1023 for a 512-pixel CCTV map. The game draws
    // only 512 pixels but samples the entire texture, displacing the camera cones.
    val edit = Edit(
        0xa0bc6e,
        hex("89 c2 c1 ea 1f 01 c2 d1 fa 39 d3 7e 07 eb 20"),
        hex(
            "85 db 7e 41 " +       // Reject non-positive sizes at the existing error return.
            "8d 53 ff 85 da " +    // Test size & (size - 1).
            "75 07 " +             // Other sizes enter the original halving loop at 0xe0bc80.
            "89 d8 eb 20"          // Return the requested size via the original epilogue.
        )
    )
}
