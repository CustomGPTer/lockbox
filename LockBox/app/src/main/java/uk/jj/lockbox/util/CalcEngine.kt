// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.util

import uk.jj.lockbox.*

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** A small, real calculator: + − × ÷, brackets, percent, decimals. */
object CalcEngine {
    class CalcError(val textId: Int, message: String) : Exception(message)

    private val MC = MathContext(20, RoundingMode.HALF_EVEN)

    fun evaluate(expr: String): String {
        val p = Parser(expr.replace(" ", "").replace(",", ""))
        val v = p.expr()
        if (!p.atEnd()) throw CalcError(R.string.lb_error, "Error")
        return format(v)
    }

    fun format(v: BigDecimal): String {
        val r = v.round(MathContext(12, RoundingMode.HALF_EVEN)).stripTrailingZeros()
        if (r.signum() == 0) return "0"
        val plain = r.toPlainString()
        return if (plain.length <= 16) plain else r.toString().replace("E+", "E")
    }

    private class Parser(val s: String) {
        var i = 0
        fun atEnd() = i >= s.length
        private fun peek(): Char = if (i < s.length) s[i] else '\u0000'

        fun expr(): BigDecimal {
            var v = term()
            while (true) {
                when (peek()) {
                    '+' -> { i++; v = v.add(term(), MC) }
                    '-', '−' -> { i++; v = v.subtract(term(), MC) }
                    else -> return v
                }
            }
        }

        fun term(): BigDecimal {
            var v = factor()
            while (true) {
                when (peek()) {
                    '×', '*' -> { i++; v = v.multiply(factor(), MC) }
                    '÷', '/' -> {
                        i++
                        val d = factor()
                        if (d.signum() == 0) throw CalcError(R.string.lb_can_t_divide_by_zero, "Can't divide by zero")
                        v = v.divide(d, MC)
                    }
                    '(' -> v = v.multiply(factor(), MC)
                    else -> return v
                }
            }
        }

        fun factor(): BigDecimal {
            if (peek() == '-' || peek() == '−') { i++; return factor().negate() }
            if (peek() == '+') { i++; return factor() }
            var v = primary()
            while (peek() == '%') { i++; v = v.divide(BigDecimal(100), MC) }
            return v
        }

        fun primary(): BigDecimal {
            if (peek() == '(') {
                i++
                val v = expr()
                if (peek() == ')') i++
                return v
            }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (start == i) throw CalcError(R.string.lb_error, "Error")
            return try { BigDecimal(s.substring(start, i)) } catch (e: NumberFormatException) { throw CalcError(R.string.lb_error, "Error") }
        }
    }
}
