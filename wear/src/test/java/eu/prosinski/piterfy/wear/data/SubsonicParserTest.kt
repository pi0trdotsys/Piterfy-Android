package eu.prosinski.piterfy.wear.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SubsonicParserTest {
    private fun ok(body: String) = SubsonicParser.response("""{"subsonic-response":{"status":"ok","version":"1.16.1"${if (body.isBlank()) "" else ",$body"}}}""")

    @Test fun `status failed rzuca wyjatek z kodem`() {
        try {
            SubsonicParser.response("""{"subsonic-response":{"status":"failed","error":{"code":40,"message":"Wrong"}}}""")
            fail()
        } catch (e: SubsonicException) {
            assertEquals(40, e.code)
            assertTrue(e.isAuth)
            assertEquals("Wrong", e.message)
        }
    }

    @Test fun `nie-JSON i obca odpowiedz to blad`() {
        listOf("<html>", "{}", "[]", "").forEach { text ->
            try { SubsonicParser.response(text); fail(text) } catch (e: SubsonicException) { assertEquals(0, e.code) }
        }
    }

    @Test fun `albumy`() {
        val albums = SubsonicParser.albumList(ok("""
            "albumList2":{"album":[{"id":"a1","name":"Jeden","artist":"X","artistId":"r1","coverArt":"c","songCount":"12","year":1999},{"id":"a2","title":"Dwa"}]}"""))
        assertEquals(2, albums.size)
        assertEquals(Album("a1", "Jeden", "X", "r1", "c", 12, 1999), albums[0])
        assertEquals("Dwa", albums[1].name)
    }

    @Test fun `pusta odpowiedz daje pusta liste`() {
        assertTrue(SubsonicParser.albumList(ok("")).isEmpty())
        assertTrue(SubsonicParser.albumList(ok(""""albumList2":{}""")).isEmpty())
    }

    @Test fun `pojedynczy obiekt zamiast tablicy tez dziala`() {
        val albums = SubsonicParser.albumList(ok(""""albumList2":{"album":{"id":"a1","name":"Solo"}}"""))
        assertEquals(listOf("Solo"), albums.map { it.name })
    }

    @Test fun `wykonawcy z indeksow`() {
        val artists = SubsonicParser.artists(ok(""""artists":{"index":[{"name":"A","artist":[{"id":"1","name":"Abba","albumCount":3}]},{"name":"B","artist":[{"id":"2","name":"Beatles"}]}]}"""))
        assertEquals(listOf("Abba", "Beatles"), artists.map { it.name })
        assertEquals(3, artists[0].albumCount)
    }

    @Test fun `utwory albumu`() {
        val songs = SubsonicParser.albumSongs(ok(""""album":{"id":"a","song":[{"id":"s1","title":"T","artist":"X","album":"A","albumId":"a","duration":215,"track":3,"coverArt":"c"}]}"""))
        assertEquals(Song("s1", "T", "X", "A", "a", "c", 215, 3), songs.single())
        assertEquals("s1", songs.single().mediaId)
    }

    @Test fun `playlisty i ich utwory`() {
        val lists = SubsonicParser.playlists(ok(""""playlists":{"playlist":[{"id":"p","name":"Mix","songCount":4,"coverArt":"x"}]}"""))
        assertEquals(Playlist("p", "Mix", 4, "x"), lists.single())
        val songs = SubsonicParser.playlistSongs(ok(""""playlist":{"entry":[{"id":"s1","title":"T"},{"id":"s2","title":"U"}]}"""))
        assertEquals(2, songs.size)
    }

    @Test fun `ulubione i wyszukiwanie`() {
        val starred = SubsonicParser.starred(ok(""""starred2":{"song":[{"id":"s","title":"T"}],"album":[{"id":"a","name":"A"}],"artist":[{"id":"r","name":"R"}]}"""))
        assertEquals(1, starred.songs.size); assertEquals(1, starred.albums.size); assertEquals(1, starred.artists.size)
        val result = SubsonicParser.search(ok(""""searchResult3":{}"""))
        assertTrue(result.isEmpty)
    }

    @Test fun `odcinki podcastu maja strumien i pomijaja niepobrane`() {
        val channels = SubsonicParser.podcasts(ok("""
            "podcasts":{"channel":[{"id":"c1","title":"Audycja","coverArt":"pc","description":"d","episode":[
              {"id":"e1","streamId":"s9","title":"Gotowy","duration":"1:02:03","status":"completed"},
              {"id":"e2","title":"Pobierany","status":"downloading"},
              {"id":"e3","streamId":"s10","title":"Bez statusu","duration":300}]}]}"""))
        val channel = channels.single()
        assertEquals("Audycja", channel.title)
        assertEquals(listOf("e1", "e3"), channel.episodes.map { it.id })
        val first = channel.episodes[0]
        assertTrue(first.isPodcast)
        assertEquals("s9", first.mediaId)
        assertEquals("e1", first.id)
        assertEquals(3723, first.durationSec)
        assertEquals("c1", first.channelId)
        assertEquals("Audycja", first.artist)
        assertEquals(300, channel.episodes[1].durationSec)
    }

    @Test fun `najnowsze odcinki`() {
        val episodes = SubsonicParser.newestEpisodes(ok(""""newestPodcasts":{"episode":[{"id":"e1","channelId":"c","title":"T","streamId":"s"}]}"""))
        assertEquals("c", episodes.single().channelId)
    }

    @Test fun `czas trwania w roznych formatach`() {
        fun d(v: String) = SubsonicParser.podcasts(ok(""""podcasts":{"channel":[{"id":"c","title":"t","episode":[{"id":"e","streamId":"s","duration":$v}]}]}""")).single().episodes.single().durationSec
        assertEquals(90, d("90"))
        assertEquals(90, d("\"90\""))
        assertEquals(90, d("\"1:30\""))
        assertEquals(90, d("90.4"))
        assertEquals(0, d("\"abc\""))
        assertEquals(0, d("null"))
    }

    @Test fun `stacje radiowe bez adresu sa pomijane`() {
        val stations = SubsonicParser.radio(ok(""""internetRadioStations":{"internetRadioStation":[{"id":"1","name":"Jedynka","streamUrl":"http://r/1","homePageUrl":"http://r"},{"id":"2","name":"Zepsuta"},{"id":"3","streamUrl":"http://r/3"}]}"""))
        assertEquals(listOf("Jedynka", "http://r/3"), stations.map { it.name })
        assertFalse(stations.any { it.streamUrl.isEmpty() })
    }

    @Test fun `nieznane pola nie szkodza`() {
        val songs = SubsonicParser.randomSongs(ok(""""randomSongs":{"song":[{"id":"s","title":"T","nowe":{"a":1},"replayGain":{"trackGain":-3.2}}]}"""))
        assertEquals("T", songs.single().title)
    }
}
