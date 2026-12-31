package com.riyadm.syncpipit.core.util

import java.util.BitSet
import java.util.Locale

/**
 * One include/exclude pattern.
 *
 * Matched case-insensitively against the path below the pair root, written with a leading slash ("/Trips/a.jpg").
 * A pattern without a leading slash matches at any depth. `?` one character, `*` any run without a slash, `**` any run,
 * `[abc]` / `[!abc]` / `[a-z]` classes, `{jpg,png}` alternatives, `{1..80}` a whole number in that range, `\` escapes.
 *
 * Matching walks the set of reachable positions, so no pattern can blow up the way a backtracking regex can.
 */
class NamePattern private constructor(val source: String, private val tokens: List<Token>) {

    /** True if [path] (relative, no leading slash) or any folder above it matches. */
    fun matches(path: String): Boolean {
        val points = ("/" + path.trimStart('/')).lowercase(Locale.ROOT).codePoints().toArray()
        for (end in 1..points.size) {
            if ((end == points.size || points[end] == SLASH) && matchesPrefix(points, end)) return true
        }
        return false
    }

    private fun matchesPrefix(input: IntArray, end: Int): Boolean {
        val start = BitSet(end + 1).apply { set(0) }
        return run(tokens, start, input, end).get(end)
    }

    private sealed interface Token {
        data class Literal(val point: Int) : Token
        data object AnyOne : Token
        data object AnyRun : Token
        data object AnyDeep : Token
        data class OneOf(val ranges: List<IntRange>, val negated: Boolean) : Token
        data class Either(val options: List<List<Token>>) : Token
        data class Number(val from: Long, val to: Long) : Token
    }

    companion object {
        private const val SLASH = '/'.code

        fun parse(line: String): NamePattern? {
            val text = line.trim()
            if (text.isEmpty()) return null
            val anchored = if (text.startsWith("/") || text.startsWith("**/")) text else "**/$text"
            val points = anchored.trimEnd('/').lowercase(Locale.ROOT).codePoints().toArray()
            return NamePattern(text, Parser(points).sequence(insideBraces = false)).takeIf { points.isNotEmpty() }
        }

        fun parseAll(lines: List<String>): List<NamePattern> = lines.mapNotNull(::parse)

        private fun isDigit(point: Int) = point in '0'.code..'9'.code

        private fun run(tokens: List<Token>, from: BitSet, input: IntArray, end: Int): BitSet =
            tokens.fold(from) { at, token -> if (at.isEmpty) at else step(token, at, input, end) }

        private fun step(token: Token, at: BitSet, input: IntArray, end: Int): BitSet {
            val next = BitSet(end + 1)
            if (token is Token.Either) {
                token.options.forEach { next.or(run(it, at, input, end)) }
                return next
            }
            if (token is Token.AnyDeep) {
                next.set(at.nextSetBit(0), end + 1)
                return next
            }
            var p = at.nextSetBit(0)
            while (p >= 0) {
                when (token) {
                    is Token.Literal -> if (p < end && input[p] == token.point) next.set(p + 1)
                    Token.AnyOne -> if (p < end && input[p] != SLASH) next.set(p + 1)
                    is Token.OneOf ->
                        if (p < end && input[p] != SLASH && token.ranges.any { input[p] in it } != token.negated) next.set(p + 1)
                    Token.AnyRun -> {
                        var q = p
                        next.set(q)
                        while (q < end && input[q] != SLASH) next.set(++q)
                    }
                    is Token.Number -> if (p < end && isDigit(input[p]) && (p == 0 || !isDigit(input[p - 1]))) {
                        var q = p
                        var value = 0L
                        while (q < end && isDigit(input[q])) {
                            if (value <= Long.MAX_VALUE / 100) value = value * 10 + (input[q] - '0'.code)
                            q++
                        }
                        if (value in token.from..token.to) next.set(q)
                    }
                    is Token.Either, Token.AnyDeep -> Unit
                }
                p = at.nextSetBit(p + 1)
            }
            return next
        }
    }

    private class Parser(private val s: IntArray) {
        private var i = 0

        fun sequence(insideBraces: Boolean): List<Token> = buildList {
            while (i < s.size) {
                val c = s[i].toChar()
                if (insideBraces && (c == ',' || c == '}')) break
                i++
                when (c) {
                    '\\' -> add(Token.Literal(if (i < s.size) s[i++] else '\\'.code))
                    '?' -> add(Token.AnyOne)
                    '*' -> if (i < s.size && s[i] == '*'.code) { i++; add(Token.AnyDeep) } else add(Token.AnyRun)
                    '[' -> add(charClass() ?: Token.Literal('['.code))
                    '{' -> add(braces() ?: Token.Literal('{'.code))
                    else -> add(Token.Literal(s[i - 1]))
                }
            }
        }

        /** Returns null and rewinds when there is no closing bracket, so the bracket is taken literally. */
        private fun charClass(): Token? {
            val close = (i + 1 until s.size).firstOrNull { s[it] == ']'.code } ?: return null
            var p = i
            val negated = s[p] == '!'.code || s[p] == '^'.code
            if (negated) p++
            val ranges = buildList {
                while (p < close) {
                    if (p + 2 < close && s[p + 1] == '-'.code) { add(s[p]..s[p + 2]); p += 3 } else { add(s[p]..s[p]); p++ }
                }
            }
            if (ranges.isEmpty()) return null
            i = close + 1
            return Token.OneOf(ranges, negated)
        }

        private fun braces(): Token? {
            val start = i
            number()?.let { return it }
            val options = mutableListOf<List<Token>>()
            while (true) {
                options += sequence(insideBraces = true)
                if (i >= s.size) { i = start; return null }
                if (s[i++] == '}'.code) return Token.Either(options)
            }
        }

        private fun number(): Token? {
            val close = (i until s.size).firstOrNull { s[it] == '}'.code } ?: return null
            val match = Regex("(\\d{1,18})\\.\\.(\\d{1,18})").matchEntire(String(s, i, close - i)) ?: return null
            i = close + 1
            val (a, b) = match.destructured
            return Token.Number(minOf(a.toLong(), b.toLong()), maxOf(a.toLong(), b.toLong()))
        }
    }
}
