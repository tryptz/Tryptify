package tf.monochrome.android.data.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The one-shot importer's format rules, against fixtures shaped like the
 * real exports: Exportify's CSV columns, Spotify's YourLibrary/Playlist
 * JSON, and both streaming-history shapes.
 */
class SpotifyExportParserTest {

    private val exportifyHeader =
        "\"Track URI\",\"Track Name\",\"Artist URI(s)\",\"Artist Name(s)\",\"Album URI\"," +
            "\"Album Name\",\"Album Artist URI(s)\",\"Album Artist Name(s)\",\"Album Release Date\"," +
            "\"Album Image URL\",\"Disc Number\",\"Track Number\",\"Track Duration (ms)\"," +
            "\"Track Preview URL\",\"Explicit\",\"Popularity\",\"ISRC\",\"Added By\",\"Added At\""

    private fun exportifyRow(
        id: String = "7ATyvp3",
        title: String = "Blue Monday",
        artist: String = "New Order",
        album: String = "Power, Corruption & Lies",
        durationMs: Long = 449000,
        isrc: String = "GBAAA8300016",
        addedAt: String = "2020-07-19T09:24:39Z",
    ): String =
        "\"spotify:track:$id\",\"$title\",\"spotify:artist:art1\",\"$artist\"," +
            "\"spotify:album:alb1\",\"$album\",\"spotify:artist:art1\",\"$artist\"," +
            "\"1983-03-07\",\"https://i.scdn.co/image/x\",\"1\",\"1\",\"$durationMs\"," +
            "\"\",\"false\",\"2\",\"$isrc\",\"\",\"$addedAt\""

    @Test
    fun `exportify csv keeps uri, isrc, duration and added date`() {
        val csv = exportifyHeader + "\n" + exportifyRow() + "\n"
        val bundle = SpotifyExportParser.parse("Road_Trip.csv", csv.toByteArray())
        assertEquals(SpotifyImportFormat.EXPORTIFY_CSV, bundle.format)
        assertEquals(1, bundle.playlists.size)
        assertEquals("Road Trip", bundle.playlists[0].name)
        val item = bundle.playlists[0].items.single()
        assertEquals("7ATyvp3", item.track.spotifyId)
        assertEquals("GBAAA8300016", item.track.isrc)
        assertEquals(449000L, item.track.durationMs)
        assertEquals("Power, Corruption & Lies", item.track.album)
        assertEquals("2020-07-19T09:24:39Z", item.addedAt)
    }

    @Test
    fun `quoted commas, quotes and newlines in titles survive`() {
        val csv = exportifyHeader + "\n" +
            exportifyRow(title = "Hello, \"\"World\"\"\nAgain") + "\n" +
            exportifyRow(id = "abc123", title = "Second") + "\n"
        val bundle = SpotifyExportParser.parse("Mix.csv", csv.toByteArray())
        val titles = bundle.playlists[0].items.map { it.track.title }
        assertEquals(listOf("Hello, \"World\"\nAgain", "Second"), titles)
    }

    @Test
    fun `liked songs and saved albums csv are told apart`() {
        val liked = SpotifyExportParser.parse(
            "liked_songs.csv",
            (exportifyHeader + "\n" + exportifyRow() + "\n").toByteArray(),
        )
        assertEquals(1, liked.likedSongs.size)
        assertTrue(liked.playlists.isEmpty())

        val albumsCsv = "\"Album URI\",\"Album Name\",\"Artist URI(s)\",\"Artist Name(s)\"," +
            "\"Album Release Date\",\"Album Image URL\",\"Added At\"\n" +
            "\"spotify:album:alb9\",\"Movement\",\"spotify:artist:art1\",\"New Order\"," +
            "\"1981-11-13\",\"https://i.scdn.co/image/y\",\"2021-01-01T00:00:00Z\"\n"
        val albums = SpotifyExportParser.parse("saved_albums.csv", albumsCsv.toByteArray())
        assertEquals(1, albums.savedAlbums.size)
        assertEquals("alb9", albums.savedAlbums[0].item.spotifyId)
        assertEquals("Movement", albums.savedAlbums[0].item.name)
        assertEquals("2021-01-01T00:00:00Z", albums.savedAlbums[0].addedAt)
    }

    @Test
    fun `local and episode csv rows are skipped with counts`() {
        val csv = exportifyHeader + "\n" +
            exportifyRow() + "\n" +
            exportifyRow(id = "x").replace("spotify:track:x", "spotify:local:me:Home:Demo:200") + "\n" +
            exportifyRow(id = "y").replace("spotify:track:y", "spotify:episode:ep1") + "\n" +
            "\"only\",\"three\",\"fields\"\n"
        val bundle = SpotifyExportParser.parse("Mix.csv", csv.toByteArray())
        assertEquals(1, bundle.playlists[0].items.size)
        assertEquals(1, bundle.skipped.localTracks)
        assertEquals(1, bundle.skipped.episodes)
        assertEquals(1, bundle.skipped.malformedRows)
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `exportify export all zip imports every surface at once`() {
        val zip = zipOf(
            "liked_songs.csv" to (exportifyHeader + "\n" + exportifyRow() + "\n"),
            "Road_Trip.csv" to (exportifyHeader + "\n" +
                exportifyRow(id = "t2", title = "True Faith") + "\n" +
                exportifyRow(id = "t2", title = "True Faith") + "\n"),
            "saved_albums.csv" to ("\"Album URI\",\"Album Name\",\"Artist Name(s)\",\"Added At\"\n" +
                "\"spotify:album:alb9\",\"Movement\",\"New Order\",\"2021-01-01T00:00:00Z\"\n"),
        )
        val bundle = SpotifyExportParser.parse("spotify_playlists.zip", zip)
        assertEquals(SpotifyImportFormat.EXPORTIFY_ZIP, bundle.format)
        assertEquals(1, bundle.likedSongs.size)
        assertEquals(1, bundle.playlists.size)
        // Duplicates in a playlist are the playlist's own; they stay.
        assertEquals(2, bundle.playlists[0].items.size)
        assertEquals(1, bundle.savedAlbums.size)
        // …but the unique song count dedupes across surfaces.
        assertEquals(2, bundle.uniqueTracks().size)
    }

    @Test
    fun `zip slip entries are skipped, never read`() {
        val zip = zipOf(
            "../evil.csv" to (exportifyHeader + "\n" + exportifyRow() + "\n"),
            "Good.csv" to (exportifyHeader + "\n" + exportifyRow(id = "t9") + "\n"),
        )
        val bundle = SpotifyExportParser.parse("export.zip", zip)
        assertEquals(1, bundle.playlists.size)
        assertEquals("Good", bundle.playlists[0].name)
        assertEquals(1, bundle.skipped.otherEntries)
    }

    @Test
    fun `yourlibrary json imports liked, albums and artists, skips podcasts`() {
        val json = """
            {
              "tracks": [
                {"artist":"New Order","album":"Power, Corruption & Lies",
                 "track":"Blue Monday","uri":"spotify:track:7ATyvp3"}
              ],
              "albums": [
                {"artist":"New Order","album":"Movement","uri":"spotify:album:alb9"}
              ],
              "artists": [
                {"name":"New Order","uri":"spotify:artist:art1"}
              ],
              "shows": [{"name":"Some Show","publisher":"P","uri":"spotify:show:s1"}],
              "episodes": [{"name":"Ep 1","show":"Some Show","uri":"spotify:episode:e1"}],
              "bannedTracks": [],
              "other": []
            }
        """.trimIndent()
        val bundle = SpotifyExportParser.parse("YourLibrary.json", json.toByteArray())
        assertEquals(SpotifyImportFormat.SPOTIFY_LIBRARY_JSON, bundle.format)
        assertEquals("7ATyvp3", bundle.likedSongs.single().track.spotifyId)
        assertEquals(1, bundle.savedAlbums.size)
        assertEquals(1, bundle.followedArtists.size)
        assertEquals(2, bundle.skipped.episodes)
    }

    @Test
    fun `playlist json keeps order and duplicates, skips local and episode items`() {
        val json = """
            {"playlists":[
              {"name":"Road Trip","lastModifiedDate":"2024-08-17","numberOfFollowers":2,
               "items":[
                 {"track":{"trackName":"Blue Monday","artistName":"New Order",
                           "albumName":"Power, Corruption & Lies",
                           "trackUri":"spotify:track:7ATyvp3"},
                  "episode":null,"audiobook":null,"localTrack":null,
                  "addedDate":"2024-08-17"},
                 {"track":null,
                  "episode":{"episodeName":"Ep","showName":"Show","episodeUri":"spotify:episode:e1"},
                  "audiobook":null,"localTrack":null,"addedDate":"2024-08-18"},
                 {"track":null,"episode":null,"audiobook":null,
                  "localTrack":{"trackName":"Demo","artistName":"Me","albumName":"Home"},
                  "addedDate":"2024-08-19"},
                 {"track":{"trackName":"Old Song","artistName":"Someone","albumName":"Then"},
                  "episode":null,"localTrack":null,"addedDate":"2024-08-20"}
               ]}
            ]}
        """.trimIndent()
        val bundle = SpotifyExportParser.parse("Playlist1.json", json.toByteArray())
        assertEquals(SpotifyImportFormat.SPOTIFY_PLAYLISTS_JSON, bundle.format)
        val playlist = bundle.playlists.single()
        assertEquals("Road Trip", playlist.name)
        assertEquals(listOf("Blue Monday", "Old Song"), playlist.items.map { it.track.title })
        assertEquals("2024-08-17", playlist.items[0].addedAt)
        assertEquals(1, bundle.skipped.episodes)
        assertEquals(1, bundle.skipped.localTracks)
        // No trackUri in the older shape: a stable synthetic id instead.
        assertTrue(playlist.items[1].track.spotifyId.startsWith("import:"))
        assertEquals(
            playlist.items[1].track.spotifyId,
            SpotifyExportParser.syntheticTrackId("Old Song", "Someone", "Then"),
        )
    }

    @Test
    fun `extended history derives recent and top, podcasts skipped`() {
        val json = """
            [
              {"ts":"2026-12-01T10:00:00Z","ms_played":200000,
               "master_metadata_track_name":"Blue Monday",
               "master_metadata_album_artist_name":"New Order",
               "master_metadata_album_album_name":"Power, Corruption & Lies",
               "spotify_track_uri":"spotify:track:7ATyvp3",
               "episode_name":null,"episode_show_name":null,"spotify_episode_uri":null},
              {"ts":"2026-12-02T10:00:00Z","ms_played":200000,
               "master_metadata_track_name":"Blue Monday",
               "master_metadata_album_artist_name":"New Order",
               "master_metadata_album_album_name":"Power, Corruption & Lies",
               "spotify_track_uri":"spotify:track:7ATyvp3",
               "episode_name":null,"episode_show_name":null,"spotify_episode_uri":null},
              {"ts":"2026-12-03T10:00:00Z","ms_played":5000,
               "master_metadata_track_name":"Skipped Song",
               "master_metadata_album_artist_name":"Someone",
               "master_metadata_album_album_name":"Skip",
               "spotify_track_uri":"spotify:track:skip1",
               "episode_name":null,"episode_show_name":null,"spotify_episode_uri":null},
              {"ts":"2026-12-04T10:00:00Z","ms_played":900000,
               "master_metadata_track_name":null,
               "master_metadata_album_artist_name":null,
               "master_metadata_album_album_name":null,
               "spotify_track_uri":null,
               "episode_name":"Ep 1","episode_show_name":"Show",
               "spotify_episode_uri":"spotify:episode:e1"}
            ]
        """.trimIndent()
        val bundle = SpotifyExportParser.parse("endsong_0.json", json.toByteArray())
        assertEquals(SpotifyImportFormat.SPOTIFY_HISTORY_JSON, bundle.format)
        assertEquals(3, bundle.historyPlays)
        assertEquals(1, bundle.skipped.episodes)
        // The 5-second skip is under the 30 s stream threshold.
        assertEquals(listOf("Blue Monday"), bundle.recentlyPlayed.map { it.track.title })
        assertEquals("Blue Monday", bundle.topTracks.getValue("long_term").first().title)
        assertEquals("New Order", bundle.topArtists.getValue("long_term").first().name)
    }

    @Test
    fun `basic history derives top and recent without ids or albums`() {
        val json = """
            [
              {"endTime":"2026-12-01 10:00","artistName":"New Order",
               "trackName":"Blue Monday","msPlayed":200000},
              {"endTime":"2026-12-02 10:00","artistName":"New Order",
               "trackName":"True Faith","msPlayed":200000},
              {"endTime":"2026-12-03 10:00","podcastName":"Show",
               "episodeName":"Ep 1","msPlayed":900000}
            ]
        """.trimIndent()
        val bundle = SpotifyExportParser.parse("StreamingHistory_music_0.json", json.toByteArray())
        assertEquals(2, bundle.historyPlays)
        assertEquals(1, bundle.skipped.episodes)
        assertEquals(
            listOf("True Faith", "Blue Monday"),
            bundle.recentlyPlayed.map { it.track.title },
        )
        assertTrue(bundle.recentlyPlayed.all { it.track.spotifyId.startsWith("import:") })
    }

    @Test
    fun `mydata zip merges library, playlists, follow and history in one shot`() {
        val zip = zipOf(
            "MyData/YourLibrary.json" to """
                {"tracks":[{"artist":"New Order","album":"Movement","track":"Dreams Never End",
                            "uri":"spotify:track:t1"}],
                 "albums":[],"artists":[],"shows":[],"episodes":[]}
            """.trimIndent(),
            "MyData/Playlist1.json" to """
                {"playlists":[{"name":"Road Trip","items":[
                  {"track":{"trackName":"Blue Monday","artistName":"New Order",
                            "albumName":"Power","trackUri":"spotify:track:t2"},
                   "episode":null,"localTrack":null,"addedDate":"2024-08-17"}]}]}
            """.trimIndent(),
            "MyData/Follow.json" to """
                {"followerCount":1,"followingUsersCount":0,
                 "followingArtists":[{"name":"New Order","uri":"spotify:artist:art1"}]}
            """.trimIndent(),
            "MyData/StreamingHistory_music_0.json" to """
                [{"endTime":"2026-12-01 10:00","artistName":"New Order",
                  "trackName":"Blue Monday","msPlayed":200000}]
            """.trimIndent(),
            "MyData/Userdata.json" to """{"username":"someone"}""",
            "MyData/Read_Me_First.pdf" to "not really a pdf",
        )
        val bundle = SpotifyExportParser.parse("my_spotify_data.zip", zip)
        assertEquals(SpotifyImportFormat.SPOTIFY_DATA_ZIP, bundle.format)
        assertEquals(1, bundle.likedSongs.size)
        assertEquals(1, bundle.playlists.size)
        assertEquals(1, bundle.followedArtists.size)
        assertEquals(1, bundle.recentlyPlayed.size)
        // Userdata.json and the PDF are counted, not fatal.
        assertEquals(2, bundle.skipped.otherEntries)
    }

    @Test
    fun `re-import merge is add-only and idempotent`() {
        val existing = listOf("a", "b", "a")
        // Same export again: nothing appended.
        assertEquals(existing, SpotifyExportParser.mergePlaylistItems(existing, existing))
        // Newer export with one more "a" and a new "c": exactly those append,
        // existing order untouched.
        assertEquals(
            listOf("a", "b", "a", "c", "a"),
            SpotifyExportParser.mergePlaylistItems(existing, listOf("a", "b", "a", "c", "a")),
        )
        // A song removed from the export stays: imports never delete.
        assertEquals(existing, SpotifyExportParser.mergePlaylistItems(existing, listOf("a")))
    }

    @Test
    fun `a file with nothing importable fails with a message to show`() {
        try {
            SpotifyExportParser.parse("notes.txt", "hello".toByteArray())
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Exportify"))
        }
    }
}
