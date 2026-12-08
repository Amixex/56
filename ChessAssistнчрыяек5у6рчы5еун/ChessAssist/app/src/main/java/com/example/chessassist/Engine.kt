package com.example.chessassist

import java.io.BufferedReader
import java.io.BufferedWriter

/** Обёртка над Stockfish (UCI). Бинарник лежит в jniLibs как libstockfish.so. */
class Engine(nativeLibDir: String) {
    data class Result(val move: String, val eval: String)

    private val proc = ProcessBuilder("$nativeLibDir/libstockfish.so").redirectErrorStream(true).start()
    private val w: BufferedWriter = proc.outputStream.bufferedWriter()
    private val r: BufferedReader = proc.inputStream.bufferedReader()

    init {
        send("uci"); waitFor("uciok")
        send("setoption name Threads value 2")
        send("setoption name Hash value 64")
        send("isready"); waitFor("readyok")
    }

    private fun send(s: String) { w.write(s); w.newLine(); w.flush() }

    private fun waitFor(token: String) {
        while (true) {
            val l = r.readLine() ?: return
            if (l.startsWith(token)) return
        }
    }

    @Synchronized
    fun best(fen: String, ms: Int): Result? {
        send("position fen $fen")
        send("go movetime $ms")
        val blackToMove = fen.split(" ").getOrNull(1) == "b"
        var eval = ""
        while (true) {
            val l = r.readLine() ?: return null
            if (l.startsWith("info") && " score " in l) {
                val t = l.split(" ")
                val i = t.indexOf("score")
                val v = t.getOrNull(i + 2)?.toIntOrNull()
                if (v != null) {
                    val x = if (blackToMove) -v else v          // оценка с точки зрения белых
                    eval = if (t[i + 1] == "cp") String.format("%+.2f", x / 100.0) else "M$x"
                }
            }
            if (l.startsWith("bestmove")) {
                val m = l.split(" ").getOrNull(1) ?: return null
                return if (m == "(none)") null else Result(m, eval)
            }
        }
    }

    fun close() {
        try { send("quit") } catch (_: Exception) {}
        proc.destroy()
    }
}
