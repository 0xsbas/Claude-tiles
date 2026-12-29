package com.example.pianotiles

/** dur = time to the next note, in quarter beats. */
class Note(val midi: Int, val dur: Float)
class Song(val title: String, val composer: String, val notes: List<Note>)

/** Loaded from src/main/resources/songs.txt: title|composer|midi:eighthsOfABeat ... */
val SONGS: List<Song> by lazy {
    Song::class.java.getResourceAsStream("/songs.txt")!!.bufferedReader(Charsets.UTF_8).readLines().map { line ->
        val (t, c, n) = line.split("|")
        Song(t, c, n.split(" ").map {
            val (m, d) = it.split(":")
            Note(m.toInt(), d.toInt() / 8f)
        })
    }
}
