package com.health.openscale.core.usecase

import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.model.UserEvaluationContext
import org.junit.Test

class MeasurementEvaluationUseCasesTest {
    private val evaluator = MeasurementEvaluationUseCases()
    private val user = UserEvaluationContext(GenderType.MALE, 180f, 0L)
    private val female = user.copy(gender = GenderType.FEMALE)
    private val subcutaneousFat = MeasurementType(
        identity = "ble.subcutaneous_fat",
        unit = UnitType.PERCENT,
    )

    @Test
    fun subcutaneousFat_usesHealthfunMaleBand() {
        val result = evaluator.evaluate(subcutaneousFat, 12f, user, 0L)!!

        assertThat(result.lowLimit).isWithin(0.001f).of(8.6f)
        assertThat(result.highLimit).isWithin(0.001f).of(16.7f)
        assertThat(result.state).isEqualTo(EvaluationState.NORMAL)
    }

    @Test
    fun subcutaneousFat_usesHealthfunFemaleBand() {
        val result = evaluator.evaluate(subcutaneousFat, 17f, female, 0L)!!

        assertThat(result.lowLimit).isWithin(0.001f).of(18.5f)
        assertThat(result.highLimit).isWithin(0.001f).of(26.7f)
        assertThat(result.state).isEqualTo(EvaluationState.LOW)
    }

    @Test
    fun subcutaneousFat_aboveBand_isHigh() {
        val result = evaluator.evaluate(subcutaneousFat, 27f, female, 0L)!!

        assertThat(result.state).isEqualTo(EvaluationState.HIGH)
    }

    @Test
    fun unclassifiedDeviceMeasurement_remainsUnevaluated() {
        val type = MeasurementType(identity = "ble.metabolic_age", unit = UnitType.NONE)

        assertThat(evaluator.evaluate(type, 37f, user, 0L)).isNull()
    }
}
