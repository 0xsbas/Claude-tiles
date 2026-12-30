package com.example.pianotiles

/** dur = beats until the next tile. extras = accompaniment played during a hold (position 0..1, midi). */
class Note(val midi: Int, val dur: Float, val hold: Boolean, val extras: List<Pair<Float, Int>>)
class Song(val title: String, val composer: String, val notes: List<Note>)

val SONGS: List<Song> by lazy {
    Song::class.java.getResourceAsStream("/songs.txt")!!.bufferedReader(Charsets.UTF_8).readLines().map { line ->
        val (title, composer, data) = line.split("|")
        Song(title, composer, data.split(" ").map { token ->
            val p = token.split(":")
            val span = p[1].toFloat()
            val extras = if (p.size > 2 && p[2].isNotEmpty()) p[2].split(",").map {
                val (at, midi) = it.split(".")
                at.toInt() / span to midi.toInt()
            } else emptyList()
            Note(p[0].toInt(), span / 8f, p.size > 2, extras)
        })
    }
}
