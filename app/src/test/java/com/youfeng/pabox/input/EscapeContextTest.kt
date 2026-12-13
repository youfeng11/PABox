package com.youfeng.pabox.input

import com.youfeng.pabox.R
import org.junit.Assert.*
import org.junit.Test

class EscapeContextTest {
    @Test fun ignoresSnapshotsWithoutGuestReadiness() {
        assertNull(EscapeContext.decode(0))
        assertNull(EscapeContext.decode((3L shl 32) or (200L shl 16) or 300))
    }
    @Test fun decodesTargetAndNativeActionWithoutMixingTheCoordinates() {
        val packed = (15L shl 40) or (3L shl 32) or (2401L shl 16) or 1107
        val state = EscapeContext.decode(packed)!!
        assertEquals(2401, state.x); assertEquals(1107, state.y)
        assertTrue(state.hasPoint); assertTrue(state.hasTarget); assertTrue(state.canAttack)
        assertFalse(state.hasAlternatives)
        assertTrue(state.copy(flags = 31).hasAlternatives)
        assertEquals(R.string.escape_recruit, state.actionLabel)
        assertEquals(R.string.escape_pick_up, state.copy(action = 2).actionLabel)
        assertEquals(R.string.escape_dig, state.copy(action = 8).actionLabel)
    }
    @Test fun decodesFightControlsWithoutASelectedTarget() {
        val surrender = EscapeContext.decode(105L shl 40)!!
        assertTrue(surrender.canEndFight)
        assertTrue(surrender.willSurrender)
        assertFalse(surrender.hasPoint)
        assertFalse(surrender.hasTarget)
        val finish = EscapeContext.decode(41L shl 40)!!
        assertTrue(finish.canEndFight)
        assertFalse(finish.willSurrender)
        assertFalse(EscapeContext.decode(9L shl 40)!!.canEndFight)
    }

}
