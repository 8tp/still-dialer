package dev.chuds.stilldialer.incall

import org.junit.Assert.assertSame
import org.junit.Test

class VisibleCallSelectionTest {
    private data class FakeCall(val label: String, val state: InCallState)

    @Test
    fun ringing_call_waiting_preempts_active_call() {
        val active = FakeCall("active", InCallState.Active)
        val ringing = FakeCall("ringing", InCallState.Ringing)

        val selected = chooseVisibleCall(listOf(active, ringing), current = active) { it.state }

        assertSame(ringing, selected)
    }

    @Test
    fun active_call_returns_when_ringing_call_leaves() {
        val active = FakeCall("active", InCallState.Active)

        val selected = chooseVisibleCall(listOf(active), current = null) { it.state }

        assertSame(active, selected)
    }

    @Test
    fun equal_priority_keeps_current_call_visible() {
        val first = FakeCall("first", InCallState.Active)
        val second = FakeCall("second", InCallState.Active)

        val selected = chooseVisibleCall(listOf(first, second), current = first) { it.state }

        assertSame(first, selected)
    }

    @Test
    fun connecting_call_preempts_held_call() {
        val held = FakeCall("held", InCallState.Holding)
        val connecting = FakeCall("connecting", InCallState.Connecting)

        val selected = chooseVisibleCall(listOf(held, connecting), current = held) { it.state }

        assertSame(connecting, selected)
    }

    @Test
    fun simultaneous_ringing_calls_pick_earliest_arrival_across_iteration_orders() {
        val first = FakeCall("first", InCallState.Ringing)
        val second = FakeCall("second", InCallState.Ringing)
        val arrival = mapOf(first to 0L, second to 1L)

        val forward = chooseVisibleCall(
            listOf(first, second),
            current = null,
            arrivalOf = { arrival.getValue(it) },
        ) { it.state }
        val reversed = chooseVisibleCall(
            listOf(second, first),
            current = null,
            arrivalOf = { arrival.getValue(it) },
        ) { it.state }

        assertSame(first, forward)
        assertSame(first, reversed)
    }
}
