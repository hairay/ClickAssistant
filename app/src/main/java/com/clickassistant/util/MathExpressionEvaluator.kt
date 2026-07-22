package com.clickassistant.util

import kotlin.math.*

/**
 * 數學運算式解析器
 * 支援 + - * / % ^ 運算子、括號 ()、常用函數 (min, max, abs, floor, ceil, sin, cos)
 * 以及變數: run / n / i / loop (目前輪次), w / width (螢幕寬), h / height (螢幕高)
 */
object MathExpressionEvaluator {

    fun eval(
        expr: String,
        currentRun: Int = 1,
        screenWidth: Int = 1080,
        screenHeight: Int = 2400
    ): Double {
        val cleanExpr = expr.trim()
        if (cleanExpr.isEmpty()) return 0.0

        // 快速判斷純數字
        cleanExpr.toDoubleOrNull()?.let { return it }

        val variables = mapOf(
            "run" to currentRun.toDouble(),
            "n" to currentRun.toDouble(),
            "i" to currentRun.toDouble(),
            "loop" to currentRun.toDouble(),
            "w" to screenWidth.toDouble(),
            "width" to screenWidth.toDouble(),
            "h" to screenHeight.toDouble(),
            "height" to screenHeight.toDouble()
        )

        return try {
            Parser(cleanExpr, variables).parse()
        } catch (_: Exception) {
            0.0
        }
    }

    private class Parser(
        private val str: String,
        private val vars: Map<String, Double>
    ) {
        private var pos = -1
        private var ch = -1

        private fun nextChar() {
            ch = if (++pos < str.length) str[pos].code else -1
        }

        private fun eat(charToEat: Int): Boolean {
            while (ch == ' '.code) nextChar()
            if (ch == charToEat) {
                nextChar()
                return true
            }
            return false
        }

        fun parse(): Double {
            nextChar()
            val x = parseExpression()
            if (pos < str.length) throw RuntimeException("Unexpected: " + ch.toChar())
            return x
        }

        private fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                when {
                    eat('+'.code) -> x += parseTerm()
                    eat('-'.code) -> x -= parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                when {
                    eat('*'.code) -> x *= parseFactor()
                    eat('/'.code) -> {
                        val divisor = parseFactor()
                        x = if (divisor != 0.0) x / divisor else 0.0
                    }
                    eat('%'.code) -> {
                        val divisor = parseFactor()
                        x = if (divisor != 0.0) x % divisor else 0.0
                    }
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            if (eat('+'.code)) return parseFactor() // 正號
            if (eat('-'.code)) return -parseFactor() // 負號

            var x: Double
            val startPos = pos
            if (eat('('.code)) {
                x = parseExpression()
                eat(')'.code)
            } else if (ch >= '0'.code && ch <= '9'.code || ch == '.'.code) {
                while (ch >= '0'.code && ch <= '9'.code || ch == '.'.code) nextChar()
                x = str.substring(startPos, pos).toDouble()
            } else if (ch >= 'a'.code && ch <= 'z'.code || ch >= 'A'.code && ch <= 'Z'.code || ch == '_'.code) {
                while (ch >= 'a'.code && ch <= 'z'.code || ch >= 'A'.code && ch <= 'Z'.code || ch >= '0'.code && ch <= '9'.code || ch == '_'.code) nextChar()
                val name = str.substring(startPos, pos).lowercase()

                // 判斷是否為函數呼叫
                if (eat('('.code)) {
                    val arg1 = parseExpression()
                    var arg2 = 0.0
                    if (eat(','.code)) {
                        arg2 = parseExpression()
                    }
                    eat(')'.code)
                    x = when (name) {
                        "min" -> min(arg1, arg2)
                        "max" -> max(arg1, arg2)
                        "abs" -> abs(arg1)
                        "floor" -> floor(arg1)
                        "ceil" -> ceil(arg1)
                        "round" -> round(arg1)
                        "sqrt" -> sqrt(arg1)
                        "sin" -> sin(arg1)
                        "cos" -> cos(arg1)
                        else -> arg1
                    }
                } else {
                    x = vars[name] ?: 0.0
                }
            } else {
                throw RuntimeException("Unexpected: " + ch.toChar())
            }

            if (eat('^'.code)) x = x.pow(parseFactor())

            return x
        }
    }
}
