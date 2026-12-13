package com.youfeng.pabox.gamepatch

import com.youfeng.pabox.gamepatch.GameBinaryPatch.Edit

/** The Jailhouse 1.02, Linux x86-64. Both loops keep the original update frequency. */
internal object NeedsSystemPatch {
    // NeedsSystem::Update, 0xc1e003..0xc1e0e0. No callbacks until the timer check.
    private val update = Edit(
        0x81e003,
        hex(
            "41 83 7d 34 01 41 bc 08 00 00 00 bd 01 00 00 00 0f 8e c7 00 00 00 0f 1f " +
            "80 00 00 00 00 49 8b 45 28 4a 8b 1c 20 48 85 db 0f 84 9e 00 00 00 f3 0f " +
            "10 43 34 8b 7b 20 0f 2e 43 30 0f 97 43 38 e8 5a 47 f1 ff f6 40 64 04 74 " +
            "79 f3 0f 10 43 34 66 0f ef c9 f3 0f 5c 05 db 20 40 00 66 0f ef e4 48 8b " +
            "05 60 fa 95 00 48 63 53 20 0f 28 d4 48 8b 80 f0 1c 00 00 f3 0f c2 c8 02 " +
            "f3 0f 10 05 c1 ff 3f 00 48 8d 04 90 0f 54 c1 0f 55 cc 0f 28 d9 f3 0f 10 " +
            "0d a8 ff 3f 00 0f 56 d8 f3 0f 10 43 30 f3 0f 5c 05 90 20 40 00 f3 0f c2 " +
            "d0 02 0f 54 ca 0f 55 d4 0f 56 d1 0f 28 c2 f3 0f 58 c3 f3 0f 58 00 f3 0f " +
            "11 00 f3 0f 10 43 30 f3 0f 11 43 34 83 c5 01 49 83 c4 08 41 3b 6d 34 0f " +
            "8c 40 ff ff ff"
        ),
        hex(
            // Skip slot zero. Empty lists rejoin the timer check at 0xc1e0e0.
            "41 83 7d 34 01 41 bc 08 00 00 00 bd 01 00 00 00 0f 8e c7 00 00 00 " +
            // Load the slots, need definitions, count, threshold and signed weights once.
            "4d 8b 45 28 4c 8b 0c 25 00 60 55 01 44 8b 14 25 ec 5f 55 01 f3 0f 10 2c " +
            "25 38 01 02 01 f3 0f 10 34 25 40 e0 01 01 f3 0f 10 3c 25 44 e0 01 01 66 " +
            "0f ef e4 " +
            // Skip null slots. Record whether the previous value exceeded the current one.
            "4b 8b 1c 20 48 85 db 74 6f f3 0f 10 43 34 f3 0f 10 4b 30 0f 2e c1 0f 97 " +
            "43 38 " +
            // GetNeed uses definition zero for invalid IDs. Keep the original ID in rdx.
            "48 63 53 20 31 c0 85 d2 78 09 44 39 d2 7d 04 48 6b c2 70 " +
            // Only flag 4 contributes to the world count.
            "41 f6 44 01 64 04 74 3e " +
            // Subtract 100 from each value and mask -1 (previous) and +1 (current).
            "f3 0f 5c c5 0f 28 d4 f3 0f c2 d0 02 0f 54 d7 0f 28 c1 f3 0f 5c c5 0f 28 " +
            "dc f3 0f c2 d8 02 0f 54 de " +
            // Add the signed delta to the world total in the same scalar order.
            "f3 0f 58 da 48 8b 04 25 c8 da 57 01 48 8b 80 f0 1c 00 00 f3 0f 58 1c 90 " +
            "f3 0f 11 1c 90 " +
            // Save the current value and advance to the next slot.
            "f3 0f 11 4b 34 ff c5 49 83 c4 08 41 3b 6d 34 0f 8c 78 ff ff ff eb 0a " +
            // Padding to the unchanged timer check.
            "90 90 90 90 90 90 90 90 90 90"
        )
    )

    // Update_PassiveProviders, 0xc1de9f..0xc1df5a. Resume at the existing ChangeNeed
    // call so both callbacks keep their original arguments, order and unwind locations.
    private val passiveProviders = Edit(
        0x81de9f,
        hex(
            "45 31 ed 45 31 e4 eb 1e 66 0f 1f 84 00 00 00 00 00 41 83 c4 01 49 83 c5 " +
            "08 44 3b a3 b4 00 00 00 0f 8d bb 00 00 00 48 8b 05 f4 c0 8a 00 4c 89 ee " +
            "48 03 b3 a8 00 00 00 48 8b b8 98 01 00 00 48 81 c7 68 1b 00 00 e8 a7 49 " +
            "f1 ff 48 85 c0 74 c2 48 8b 15 cb c0 8a 00 48 8b 8a 98 01 00 00 48 63 50 " +
            "08 48 c1 e2 07 48 03 91 b0 1b 00 00 48 8b 4d 20 f3 0f 10 41 4c f3 0f 10 " +
            "49 48 f3 0f 5c 40 18 f3 0f 5c 48 14 f3 0f 10 52 5c f3 0f 59 d2 f3 0f 59 " +
            "c0 f3 0f 59 c9 f3 0f 58 c1 0f 2e d0 0f 82 6f ff ff ff f3 0f 10 5c 24 04 " +
            "8b 72 40 48 89 ef f3 0f 59 5a 44 48 89 44 24 08 0f 28 c3"
        ),
        hex(
            // Use r12 as the index. Reload the room list on every visit.
            "45 31 e4 48 8b 8b a8 00 00 00 42 8b 54 e1 04 eb 11 " +
            // The original callback returns here. Recheck length before reading another ID.
            "49 ff c4 44 3b a3 b4 00 00 00 7c e6 e9 bf 00 00 00 " +
            // Resolve the current world and provider library once per entry.
            "48 8b 3c 25 c0 9f 4c 01 48 8b bf 98 01 00 00 48 81 c7 68 1b 00 00 " +
            // Check signed slot bounds, occupancy and provider pointer.
            "85 d2 78 d5 3b 57 34 7d d0 48 8b 77 40 80 3c 16 00 74 c6 48 8b 77 38 48 " +
            "8b 04 d6 48 85 c0 74 b9 " +
            // Reject invalid serials and compare both halves of the ID, including the slot.
            "83 38 ff 74 b4 4a 8b 34 e1 48 3b 30 75 ab " +
            // Index the 128-byte definition in the same library.
            "48 63 50 08 48 c1 e2 07 48 03 57 48 " +
            // Compute X and Y in parallel, then sum Y squared plus X squared.
            "48 8b 4d 20 f3 0f 7e 41 48 f3 0f 7e 48 14 0f 5c c1 0f 59 c0 0f 28 c8 0f " +
            "c6 c0 55 f3 0f 58 c1 " +
            // Reject out-of-range and unordered distances.
            "f3 0f 10 52 5c f3 0f 59 d2 0f 2e d0 0f 82 6e ff ff ff " +
            // Pass dt * rate and the need ID. Save the provider for the second callback.
            "f3 0f 10 44 24 04 8b 72 40 48 89 ef f3 0f 59 42 44 48 89 44 24 08 90 90"
        )
    )

    val edits = listOf(update, passiveProviders)
}
