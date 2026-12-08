package com.youfeng.pabox.gamepatch

import com.youfeng.pabox.gamepatch.GameBinaryPatch.Edit

/** Enables DLC checks in the supported The Jailhouse 1.02 Linux executable. */
internal object DlcAvailabilityPatch {
    private val returnTrue = hex("b8 01 00 00 00 c3")

    val edits = listOf(
        // DLCShop::IsDLCInstalled(int, bool).
        Edit(0x334920, hex("48 83 ec 18 83 ff ff"), returnTrue + hex("90")),
        // SteamWrapper::IsDLCOwned(int) const.
        Edit(0x656ed0, hex("8b 8f cc 05 00 00"), returnTrue),
        // PopsWrapper::IsDLCOwned(int) const.
        Edit(0xac0b90, hex("8b 4f 14 48 8b 57 08"), returnTrue + hex("90")),
        // SteamWrapper::Init's ISteamApps::BIsDlcInstalled call returns true locally.
        Edit(0x656b16, hex("ff 50 38"), hex("b0 01 90")),
    )
}
