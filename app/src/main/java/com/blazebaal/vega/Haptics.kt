package com.blazebaal.vega

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator

/** Vibrazioni leggere e precise (stile iPhone), se il telefono le supporta. */
object Haptics {
    private fun vibrator(context: Context): Vibrator? =
        if (VegaApp.instance.prefs.haptics.value) context.getSystemService(Vibrator::class.java) else null

    private fun play(context: Context, primitives: List<Pair<Int, Float>>, fallback: Int) {
        val v = vibrator(context) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && v.areAllPrimitivesSupported(*primitives.map { it.first }.toIntArray())) {
                val composition = VibrationEffect.startComposition()
                primitives.forEachIndexed { i, (id, scale) -> composition.addPrimitive(id, scale, if (i == 0) 0 else 60) }
                v.vibrate(composition.compose())
            } else {
                v.vibrate(VibrationEffect.createPredefined(fallback))
            }
        }
    }

    /** Appena tocchi l'orb: un tocchetto leggero. */
    fun tick(context: Context) =
        play(context, listOf(VibrationEffect.Composition.PRIMITIVE_TICK to 0.6f), VibrationEffect.EFFECT_TICK)

    /** Quando rilasci: un "clic" morbido. */
    fun release(context: Context) =
        play(context, listOf(VibrationEffect.Composition.PRIMITIVE_CLICK to 0.5f), VibrationEffect.EFFECT_CLICK)

    /** Vega ti ha sentito. */
    fun click(context: Context) =
        play(context, listOf(VibrationEffect.Composition.PRIMITIVE_CLICK to 0.8f), VibrationEffect.EFFECT_CLICK)

    /** Due tocchi: "sono pronta, tieni premuto". */
    fun double(context: Context) =
        play(
            context,
            listOf(VibrationEffect.Composition.PRIMITIVE_TICK to 0.7f, VibrationEffect.Composition.PRIMITIVE_TICK to 0.9f),
            VibrationEffect.EFFECT_DOUBLE_CLICK,
        )
}
