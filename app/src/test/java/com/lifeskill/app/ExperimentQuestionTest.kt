package com.lifeskill.app

import com.lifeskill.app.model.*
import org.junit.Assert.*
import org.junit.Test

class ExperimentQuestionTest {
    @Test fun simulationOnlyAcceptsRegisteredInputs() {
        val wave = TeachingSimulations.wave
        val snapshot = ExperimentQuestion.snapshot(wave, 1.25, listOf(1.5))
        assertTrue(snapshot.contains("频率=1.5 Hz"))
        assertTrue(snapshot.contains("1.25秒"))
        assertFalse(snapshot.contains("game."))
        listOf(emptyList(), listOf(1.0, 2.0), listOf(4.0), listOf(.55), listOf(Double.NaN)).forEach {
            assertThrows(IllegalArgumentException::class.java) { ExperimentQuestion.snapshot(wave, 1.0, it) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExperimentQuestion.snapshot(wave, Double.POSITIVE_INFINITY, listOf(1.5))
        }
    }

    @Test fun questionIncludesCurrentValuesAndKeepsExistingText() {
        val block = LinkedExperiments.profit
        val values = ExperimentMath.update(block.initial, block.parameters, "volume", 40.0)
        val snapshot = ExperimentQuestion.snapshot(block, values)
        assertTrue(snapshot.contains("销量=40 件（步长10）"))
        assertTrue(snapshot.contains("利润=-100 元"))
        assertTrue(snapshot.contains("(单价-单位成本)*销量-500"))
        assertTrue(ExperimentQuestion.draft("", snapshot).endsWith("为什么会出现这个结果？"))
        assertTrue(ExperimentQuestion.draft("我的问题", snapshot).endsWith("我的问题"))
    }
}
