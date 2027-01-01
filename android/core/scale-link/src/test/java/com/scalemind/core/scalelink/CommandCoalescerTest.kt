package com.scalemind.core.scalelink

import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.transport.CommandCoalescer
import com.scalemind.core.scalelink.transport.CommandDispatchDecision
import org.junit.Assert.assertEquals
import org.junit.Test

class CommandCoalescerTest {

    @Test
    fun `rapid duplicate tare commands are coalesced within cooldown`() {
        val coalescer = CommandCoalescer(tareCooldownMs = 200L)
        assertEquals(CommandDispatchDecision.SEND, coalescer.evaluate(ScaleCommand.Tare, 1_000L))
        assertEquals(CommandDispatchDecision.COALESCED_DUPLICATE, coalescer.evaluate(ScaleCommand.Tare, 1_100L))
        assertEquals(CommandDispatchDecision.SEND, coalescer.evaluate(ScaleCommand.Tare, 1_250L))
    }

    @Test
    fun `identical stream rate coalesces while changed rate passes immediately`() {
        val coalescer = CommandCoalescer(streamRateCooldownMs = 300L)
        assertEquals(CommandDispatchDecision.SEND, coalescer.evaluate(ScaleCommand.StreamRate(20), 1_000L))
        assertEquals(CommandDispatchDecision.COALESCED_DUPLICATE, coalescer.evaluate(ScaleCommand.StreamRate(20), 1_150L))
        assertEquals(CommandDispatchDecision.SEND, coalescer.evaluate(ScaleCommand.StreamRate(10), 1_160L))
    }

    @Test
    fun `barrier command resets coalescing windows`() {
        val coalescer = CommandCoalescer(tareCooldownMs = 200L)
        assertEquals(CommandDispatchDecision.SEND, coalescer.evaluate(ScaleCommand.Tare, 1_000L))
        assertEquals(CommandDispatchDecision.SEND, coalescer.evaluate(ScaleCommand.FactoryReset, 1_050L))
        assertEquals(CommandDispatchDecision.SEND, coalescer.evaluate(ScaleCommand.Tare, 1_080L))
    }
}
