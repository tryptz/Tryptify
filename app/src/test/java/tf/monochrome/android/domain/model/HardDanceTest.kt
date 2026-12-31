package tf.monochrome.android.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which stations are hard dance. The names and tags are real directory entries. */
class HardDanceTest {

    private fun station(name: String, tags: String = "", url: String = "https://example.org/$name", votes: Int = 0) =
        RadioStation(uuid = name, name = name, url = url, tags = tags, votes = votes)

    private fun hard(name: String, tags: String = "") = station(name, tags).isHardDance

    @Test
    fun `the name is enough, however it is spelled`() {
        assertTrue(hard("I love Hardstyle"))
        assertTrue(hard("Raute Musik HappyHardcore"))
        assertTrue(hard("Q-Dance Radio"))
        assertTrue(hard("Loca FM Hard Techno"))
        assertTrue(hard("Masters of Hardcore Radio"))
    }

    @Test
    fun `a third of the tags is enough`() {
        assertTrue(hard("Truckers Rave", "gabber,hard house,hard techno,hard trance,hardcore,hardstyle"))
        assertTrue(hard("Smrteam", "Live,Hands Up,Minimal,Rave,Techno,Hardstyle,Hardtekk,Hardcore,Frenchcore"))
        assertTrue(hard("Elitedance", "Hardstyle"))
        assertTrue(hard("RAVE", "atomicradio,hard dance,hardstyle,rave,techno"))
    }

    @Test
    fun `one tag among many is not`() {
        assertFalse(hard("Habmusic", "Pop,Rock,House,Hands Up,Mallorca,Hardstyle,Rap,Dance,Dance & Electronic"))
        assertFalse(hard("Looplive", "Dance,Dance & Electronic,House,Techno,Hardstyle,Hits,Deep House,Trance,Club"))
    }

    @Test
    fun `a list of every genre there is does not count, even with the name`() {
        val everything = (1..40).joinToString(",") { "tag $it" } + ",hardstyle"
        assertFalse(hard("TOP 100 CLUB CHARTS | Hardstyle", everything))
    }

    @Test
    fun `hardcore punk, metal and rap are not hard dance`() {
        assertFalse(hard("punk irratia", "hardcore,punk"))
        assertFalse(hard("Laut.fm Hardcore", "hardcore,hardcore punk"))
        assertFalse(hard("beatdownx", "deathcore,hardcore,metal,metalcore"))
        assertFalse(hard("CRN - Hardcore Rap/Horrorcore", "hardcore rap,horrorcore"))
        assertFalse(hard("Vagalume.FM - Hardcore & Metalcore", "vagalume.fm"))
        assertTrue(hard("Kniteforce Radio", "drum & bass,hardcore,jungle"))
    }

    @Test
    fun `a laut fm stream both directories list is shown once, by the one with votes`() {
        val found = listOf(
            station("Hardtekk Radio", url = "https://hardtekk-radio.stream.laut.fm/hardtekk-radio"),
            station("Hardtekk Radio (directory)", url = "http://stream.laut.fm/hardtekk-radio?ref=x", votes = 1),
            station("Hardstyle FM", url = "https://hardstyle.stream.laut.fm/hardstyle"),
        )
        assertEquals(listOf("Hardtekk Radio (directory)", "Hardstyle FM"), hardDanceStations(found).map { it.name })
    }
}
