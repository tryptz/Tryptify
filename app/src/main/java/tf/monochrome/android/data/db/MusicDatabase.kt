package tf.monochrome.android.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import tf.monochrome.android.data.db.dao.DownloadDao
import tf.monochrome.android.data.db.dao.LyricsCacheDao
import tf.monochrome.android.data.db.dao.EqPresetDao
import tf.monochrome.android.data.db.dao.FavoriteDao
import tf.monochrome.android.data.db.dao.HistoryDao
import tf.monochrome.android.data.db.dao.MixPresetDao
import tf.monochrome.android.data.db.dao.PlayEventDao
import tf.monochrome.android.data.db.dao.PlaybackStateDao
import tf.monochrome.android.data.db.dao.PlaylistDao
import tf.monochrome.android.data.db.dao.SpotifyDao
import tf.monochrome.android.data.db.entity.CachedLyricsEntity
import tf.monochrome.android.data.db.entity.DownloadedTrackEntity
import tf.monochrome.android.data.db.entity.EqPresetEntity
import tf.monochrome.android.data.db.entity.MixPresetEntity
import tf.monochrome.android.data.db.entity.FavoriteAlbumEntity
import tf.monochrome.android.data.db.entity.FavoriteArtistEntity
import tf.monochrome.android.data.db.entity.FavoriteTrackEntity
import tf.monochrome.android.data.db.entity.HistoryTrackEntity
import tf.monochrome.android.data.db.entity.PlayEventEntity
import tf.monochrome.android.data.db.entity.PlaybackQueueEntity
import tf.monochrome.android.data.db.entity.PlaybackStateEntity
import tf.monochrome.android.data.db.entity.PlaylistTrackEntity
import tf.monochrome.android.data.db.entity.SpotifyCollectionEntity
import tf.monochrome.android.data.db.entity.SpotifyImportEntity
import tf.monochrome.android.data.db.entity.SpotifyPlaylistEntity
import tf.monochrome.android.data.db.entity.SpotifyPlaylistItemEntity
import tf.monochrome.android.data.db.entity.SpotifyTrackEntity
import tf.monochrome.android.data.db.entity.UserPlaylistEntity
import tf.monochrome.android.data.collections.db.CollectionAlbumArtistCrossRef
import tf.monochrome.android.data.collections.db.CollectionAlbumEntity
import tf.monochrome.android.data.collections.db.CollectionArtistEntity
import tf.monochrome.android.data.collections.db.CollectionDao
import tf.monochrome.android.data.collections.db.CollectionDirectLinkEntity
import tf.monochrome.android.data.collections.db.CollectionEntity
import tf.monochrome.android.data.collections.db.CollectionTrackArtistCrossRef
import tf.monochrome.android.data.collections.db.CollectionTrackEntity
import tf.monochrome.android.data.local.db.LocalAlbumEntity
import tf.monochrome.android.data.local.db.LocalArtistEntity
import tf.monochrome.android.data.local.db.LocalFolderEntity
import tf.monochrome.android.data.local.db.LocalGenreEntity
import tf.monochrome.android.data.local.db.LocalMediaDao
import tf.monochrome.android.data.local.db.LocalTrackEntity
import tf.monochrome.android.data.local.db.ScanStateEntity

@Database(
    entities = [
        // Core library
        FavoriteTrackEntity::class,
        FavoriteAlbumEntity::class,
        FavoriteArtistEntity::class,
        HistoryTrackEntity::class,
        PlayEventEntity::class,
        UserPlaylistEntity::class,
        PlaylistTrackEntity::class,
        DownloadedTrackEntity::class,
        CachedLyricsEntity::class,
        EqPresetEntity::class,
        MixPresetEntity::class,
        // Playback session
        PlaybackStateEntity::class,
        PlaybackQueueEntity::class,
        // Local media
        LocalTrackEntity::class,
        tf.monochrome.android.data.local.db.LocalTrackEditEntity::class,
        tf.monochrome.android.data.local.db.LocalDepartedTrackEntity::class,
        LocalAlbumEntity::class,
        LocalArtistEntity::class,
        LocalGenreEntity::class,
        LocalFolderEntity::class,
        ScanStateEntity::class,
        // Collections
        CollectionEntity::class,
        CollectionArtistEntity::class,
        CollectionAlbumEntity::class,
        CollectionTrackEntity::class,
        CollectionDirectLinkEntity::class,
        CollectionTrackArtistCrossRef::class,
        CollectionAlbumArtistCrossRef::class,
        // Spotify sync
        SpotifyTrackEntity::class,
        SpotifyPlaylistEntity::class,
        SpotifyPlaylistItemEntity::class,
        SpotifyCollectionEntity::class,
        SpotifyImportEntity::class
    ],
    views = [tf.monochrome.android.data.db.entity.CountedPlay::class],
    version = 29,
    exportSchema = false
)
abstract class MusicDatabase : RoomDatabase() {
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao
    abstract fun playEventDao(): PlayEventDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun downloadDao(): DownloadDao
    abstract fun lyricsCacheDao(): LyricsCacheDao
    abstract fun eqPresetDao(): EqPresetDao
    abstract fun localMediaDao(): LocalMediaDao
    abstract fun collectionDao(): CollectionDao
    abstract fun mixPresetDao(): MixPresetDao
    abstract fun playbackStateDao(): PlaybackStateDao
    abstract fun spotifyDao(): SpotifyDao

    companion object {
        /**
         * v8 → v9: THX Spatial Audio designation. Adds the `version` +
         * `isThxSpatialAudio` columns to downloaded tracks and an
         * `isThxSpatialAudio` column to scanned local tracks, and backfills the
         * flag for existing rows whose title/album already names the release.
         * A real migration (not destructive fallback) so existing downloads and
         * library scans survive the upgrade.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloaded_tracks ADD COLUMN version TEXT")
                db.execSQL("ALTER TABLE downloaded_tracks ADD COLUMN isThxSpatialAudio INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE downloaded_tracks SET isThxSpatialAudio = 1 " +
                        "WHERE title LIKE '%THX Spatial Audio%'"
                )
                db.execSQL("ALTER TABLE local_tracks ADD COLUMN isThxSpatialAudio INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE local_tracks SET isThxSpatialAudio = 1 " +
                        "WHERE title LIKE '%THX Spatial Audio%' OR album LIKE '%THX Spatial Audio%'"
                )
            }
        }

        /**
         * v9 → v10: Dolby Atmos designation. Adds an `isDolbyAtmos` column to
         * scanned local tracks and backfills the flag for rows whose title/album
         * already names the release "Dolby Atmos". Local-only: sideloaded Atmos
         * files land in the library scan, so (unlike THX) there is no
         * `downloaded_tracks` column to add. A real migration so existing scans
         * survive the upgrade.
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE local_tracks ADD COLUMN isDolbyAtmos INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE local_tracks SET isDolbyAtmos = 1 " +
                        "WHERE title LIKE '%Dolby Atmos%' OR album LIKE '%Dolby Atmos%'"
                )
            }
        }

        /**
         * v10 → v11: per-ear AutoEQ. Adds a nullable right-channel band list to
         * saved EQ presets; NULL means a mono preset whose left list drives
         * both ears, so every existing row stays valid as-is. A real migration
         * so saved presets survive the upgrade.
         */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE eq_presets ADD COLUMN bandsRJson TEXT")
            }
        }

        /**
         * Composite index behind the library's main query, which is
         * `SELECT * FROM local_tracks ORDER BY albumArtist, album, discNumber,
         * trackNumber`. Only `albumArtist` and `album` were indexed, and never
         * together, so SQLite could not satisfy the ordering from an index and
         * built a temporary B-tree over the whole table on every emission —
         * which Room re-fires on every write to `local_tracks`, i.e. once per
         * 500-row batch during a scan.
         *
         * The index name MUST match what Room generates from the @Index
         * annotation on LocalTrackEntity (`index_<table>_<col>_<col>…`), or
         * Room's schema validation fails on open and — because the builder
         * carries fallbackToDestructiveMigration — silently drops the user's
         * library. Verified against Room's own generated CREATE INDEX output
         * for this table.
         */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_local_tracks_albumArtist_album_discNumber_trackNumber` " +
                        "ON `local_tracks` (`albumArtist`, `album`, `discNumber`, `trackNumber`)"
                )
            }
        }

        /**
         * Folded title column + index behind the "play the on-device copy"
         * lookup, which shortlisted candidates with `title LIKE 'song%'`.
         *
         * That is a prefix pattern, so it looks indexable — but SQLite's LIKE
         * is case-insensitive by default and it only applies the LIKE
         * optimisation when the column carries NOCASE collation, which an
         * existing BINARY column cannot gain without rebuilding the table. So
         * every uncached resolution scanned all of local_tracks, on the path to
         * starting playback. A pre-folded column range-scans an ordinary index
         * instead.
         *
         * The backfill uses SQLite's `lower()`, which folds ASCII only, where
         * the scanner writes Kotlin's fuller `lowercase()`. That is not a
         * regression: the LIKE it replaces folded ASCII only too. A non-ASCII
         * title written by the backfill simply keeps matching exactly as well
         * as it did before, and gets the fuller key on the next rescan.
         *
         * As with 11→12, the column type and index name must match what Room
         * generates for the annotations on LocalTrackEntity, or validation
         * fails on open and fallbackToDestructiveMigration wipes the library.
         */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_tracks` ADD COLUMN `titleSearchKey` TEXT")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_tracks_titleSearchKey` " +
                        "ON `local_tracks` (`titleSearchKey`)"
                )
                db.execSQL("UPDATE `local_tracks` SET `titleSearchKey` = lower(`title`)")
            }
        }

        /**
         * Somewhere to write down what was playing, so reopening comes back to
         * the track and the second it was left on.
         *
         * Two tables because they are written at completely different rates —
         * the blob when the queue changes, the play head every few seconds —
         * and SQLite rewrites a whole record on any UPDATE. One row would mean
         * re-writing the blob to store a number.
         *
         * Both statements are verbatim from the generated MusicDatabase_Impl.
         * Room compares the live schema against its own on open, and a mismatch
         * of so much as a column order triggers fallbackToDestructiveMigration,
         * dropping every playlist, favourite and preset. Do not hand-edit.
         */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playback_state` (`id` INTEGER NOT NULL, " +
                        "`currentIndex` INTEGER NOT NULL, `currentTrackId` INTEGER NOT NULL, " +
                        "`positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, " +
                        "`shuffleEnabled` INTEGER NOT NULL, `repeatMode` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playback_queue` (`id` INTEGER NOT NULL, " +
                        "`queueJson` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
            }
        }

        /**
         * Adds the Dolby Atmos flag to downloaded tracks, so a download of
         * TIDAL's Atmos mix keeps its badge offline. The same statement shape
         * as MIGRATION_8_9's THX column: the entity field is a plain
         * `Boolean = false`, which Room checks as INTEGER NOT NULL.
         */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloaded_tracks ADD COLUMN isDolbyAtmos INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Tempo, key and dynamic range for scanned local tracks, which the
         * library galaxy draws its planets from. All three are nullable with
         * no default, which is how Room checks a `Float?` (REAL) and an
         * `Int?` (INTEGER) field. Existing rows start empty: tempo and key are
         * filled in from their tags once, after the upgrade
         * (ScanCoordinator.backfillMusicalTagsIfStale), and dynamic range as
         * each track is played through.
         */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_tracks` ADD COLUMN `bpm` REAL")
                db.execSQL("ALTER TABLE `local_tracks` ADD COLUMN `camelotKey` INTEGER")
                db.execSQL("ALTER TABLE `local_tracks` ADD COLUMN `dynamicRange` REAL")
            }
        }

        /**
         * v16 → v17: the sampler and the pattern looper. Four new tables and
         * nothing touched that already existed, so an upgrade keeps the whole
         * library, every playlist and every saved preset.
         *
         * Every statement below has to be byte-for-byte what Room generates
         * from the annotations on `SamplerEntities.kt`, down to the index
         * names and the `ON UPDATE NO ACTION` clauses Room writes whether you
         * asked for them or not. Room validates the schema on open, and the
         * builder still carries `fallbackToDestructiveMigration` — so a
         * mismatch here does not fail loudly, it silently drops the user's
         * entire database. That is the same trap documented on 11→12.
         */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sampler_samples` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`nameKey` TEXT NOT NULL, " +
                        "`filePath` TEXT NOT NULL, " +
                        "`durationMs` INTEGER NOT NULL, " +
                        "`sampleRate` INTEGER NOT NULL, " +
                        "`channelCount` INTEGER NOT NULL, " +
                        "`frameCount` INTEGER NOT NULL, " +
                        "`category` TEXT NOT NULL, " +
                        "`tags` TEXT NOT NULL, " +
                        "`sourceTrackTitle` TEXT, " +
                        "`sourceArtist` TEXT, " +
                        "`sourceTimestampMs` INTEGER, " +
                        "`captureSource` TEXT, " +
                        "`bpm` REAL, " +
                        "`musicalKey` TEXT, " +
                        "`gain` REAL NOT NULL, " +
                        "`waveformPath` TEXT, " +
                        "`favorite` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sampler_samples_category` " +
                        "ON `sampler_samples` (`category`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sampler_samples_createdAt` " +
                        "ON `sampler_samples` (`createdAt`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sampler_samples_nameKey` " +
                        "ON `sampler_samples` (`nameKey`)"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sampler_patterns` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`bankSlot` INTEGER NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`lengthSteps` INTEGER NOT NULL, " +
                        "`stepsPerBeat` INTEGER NOT NULL, " +
                        "`beatsPerBar` INTEGER NOT NULL, " +
                        "`bpmOverride` REAL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_sampler_patterns_bankSlot` " +
                        "ON `sampler_patterns` (`bankSlot`)"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sampler_pattern_channels` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`patternId` INTEGER NOT NULL, " +
                        "`position` INTEGER NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`sampleId` INTEGER, " +
                        "`volume` REAL NOT NULL, " +
                        "`pan` REAL NOT NULL, " +
                        "`pitch` REAL NOT NULL, " +
                        "`sampleStart` REAL NOT NULL, " +
                        "`sampleEnd` REAL NOT NULL, " +
                        "`attackMs` REAL NOT NULL, " +
                        "`releaseMs` REAL NOT NULL, " +
                        "`filterHz` REAL NOT NULL, " +
                        "`reverse` INTEGER NOT NULL, " +
                        "`muted` INTEGER NOT NULL, " +
                        "`soloed` INTEGER NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, " +
                        "`colorArgb` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`patternId`) REFERENCES `sampler_patterns`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sampler_pattern_channels_patternId` " +
                        "ON `sampler_pattern_channels` (`patternId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sampler_pattern_channels_sampleId` " +
                        "ON `sampler_pattern_channels` (`sampleId`)"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sampler_pattern_steps` (" +
                        "`channelId` INTEGER NOT NULL, " +
                        "`stepIndex` INTEGER NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, " +
                        "`velocity` INTEGER NOT NULL, " +
                        "`pitch` INTEGER NOT NULL, " +
                        "`probability` INTEGER NOT NULL, " +
                        "`pan` INTEGER NOT NULL, " +
                        "`sampleStart` INTEGER NOT NULL, " +
                        "`locks` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`channelId`, `stepIndex`), " +
                        "FOREIGN KEY(`channelId`) REFERENCES `sampler_pattern_channels`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sampler_pattern_steps_channelId` " +
                        "ON `sampler_pattern_steps` (`channelId`)"
                )
            }
        }

        /**
         * v17 → v18: stem provenance. Two nullable columns on samples, saying
         * which stem a sample is and which sample it was cut from.
         *
         * Both nullable with no default, so every existing row is already
         * valid and the upgrade is two ALTERs and nothing else. `sourceSampleId`
         * is deliberately not a foreign key — deleting the source a stem came
         * from must not delete the stem, which by then is a finished sample of
         * its own.
         */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `sampler_samples` ADD COLUMN `stemType` TEXT")
                db.execSQL("ALTER TABLE `sampler_samples` ADD COLUMN `sourceSampleId` INTEGER")
            }
        }

        /**
         * 18 → 19: independent speed per channel, and per-step speed locks.
         *
         * All three columns are NOT NULL with defaults that mean "unchanged" —
         * 1.0x, not linked, no lock — so every pattern already in the library
         * keeps playing exactly as it did. A nullable column would have been
         * the easier migration and the wrong one: the engine would then have
         * to decide what null means on every trig.
         */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `sampler_pattern_channels` " +
                        "ADD COLUMN `speed` REAL NOT NULL DEFAULT 1.0",
                )
                db.execSQL(
                    "ALTER TABLE `sampler_pattern_channels` " +
                        "ADD COLUMN `linked` INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "ALTER TABLE `sampler_pattern_steps` " +
                        "ADD COLUMN `speedCode` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * v19 → v20: the sampler and the pattern looper are gone, and their
         * four tables with them. Children first, so no foreign key is left
         * pointing at a dropped table even with foreign keys enforced. The
         * migrations that built them stay above: an install still on v16 has
         * to walk through them to get here.
         */
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `sampler_pattern_steps`")
                db.execSQL("DROP TABLE IF EXISTS `sampler_pattern_channels`")
                db.execSQL("DROP TABLE IF EXISTS `sampler_patterns`")
                db.execSQL("DROP TABLE IF EXISTS `sampler_samples`")
            }
        }

        /** Which service a saved song's id belongs to (FavoriteTrackEntity.source). */
        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `favorite_tracks` ADD COLUMN `source` TEXT")
                db.execSQL("ALTER TABLE `playlist_tracks` ADD COLUMN `source` TEXT")
            }
        }

        /**
         * ReplayGain's peaks for scanned local tracks, so ReplayGain can raise
         * a quiet song as far as its peak allows. Nullable REAL with no
         * default, as MIGRATION_15_16's `bpm` is: how Room checks a `Float?`.
         * Existing rows start empty and are read from their tags once, after
         * the upgrade (ScanCoordinator's MUSICAL_TAGS_VERSION 2).
         */
        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_tracks` ADD COLUMN `rgTrackPeak` REAL")
                db.execSQL("ALTER TABLE `local_tracks` ADD COLUMN `rgAlbumPeak` REAL")
            }
        }

        /**
         * YouTube and SoundCloud songs' ids move from their plain hash into
         * their own range (SCXYT_ID_BASE), out of TIDAL's: a synced row with
         * the plain hash played another song on 1.9.5 and older. The new id is
         * the base plus the old hash's low 32 bits, so a row saved by an
         * earlier 1.9.51 build moves without knowing its song. Only rows that
         * name their service are moved; anything already in the range stays.
         */
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(scxytIdMove("favorite_tracks", "id"))
                db.execSQL(scxytIdMove("playlist_tracks", "trackId"))
                db.execSQL(scxytIdMove("play_events", "trackId"))
            }
        }

        /** The listener's own corrections to local songs' tags (Edit info), kept apart from the scanned rows. */
        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `local_track_edits` (`filePath` TEXT NOT NULL, " +
                        "`title` TEXT, `artist` TEXT, `albumArtist` TEXT, `album` TEXT, `genre` TEXT, " +
                        "`year` INTEGER, `trackNumber` INTEGER, `discNumber` INTEGER, PRIMARY KEY(`filePath`))",
                )
            }
        }

        /**
         * An AutoEQ preset keeps the headphone and measured curves it was
         * fitted from (`PresetHeadphone`), so loading it shows them. Rows from
         * before have none, and loading one clears the headphone picker.
         */
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `eq_presets` ADD COLUMN `headphoneJson` TEXT")
            }
        }

        /**
         * Tracks removed from the library, remembered by size, name and date
         * so a file that was moved gets its row number back (`TrackMoves`).
         */
        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `local_departed_tracks` (`id` INTEGER NOT NULL, " +
                        "`filePath` TEXT NOT NULL, `fileSizeBytes` INTEGER NOT NULL, `lastModified` INTEGER NOT NULL, " +
                        "`dynamicRange` REAL, `departedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
            }
        }

        /**
         * v26 → v27: the Spotify sync's tables (see SpotifyEntities). New
         * tables only, so nothing existing moves.
         */
        val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `spotify_tracks` (`spotifyId` TEXT NOT NULL, " +
                        "`uri` TEXT NOT NULL, `title` TEXT NOT NULL, `artists` TEXT NOT NULL, " +
                        "`album` TEXT NOT NULL, `albumId` TEXT, `durationMs` INTEGER NOT NULL, " +
                        "`explicit` INTEGER NOT NULL, `isrc` TEXT, `imageUrl` TEXT, " +
                        "`isLocal` INTEGER NOT NULL, `likedAt` TEXT, `matchState` TEXT NOT NULL, " +
                        "`catalogId` INTEGER, `catalogSource` TEXT, `lastSyncedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`spotifyId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_spotify_tracks_isrc` ON `spotify_tracks` (`isrc`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_spotify_tracks_matchState` ON `spotify_tracks` (`matchState`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `spotify_playlists` (`spotifyId` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, `description` TEXT, `ownerId` TEXT, `ownerName` TEXT, " +
                        "`isPublic` INTEGER, `collaborative` INTEGER NOT NULL, `snapshotId` TEXT, " +
                        "`totalTracks` INTEGER NOT NULL, `imageUrl` TEXT, `metadataOnly` INTEGER NOT NULL, " +
                        "`tryptPlaylistId` TEXT, `archived` INTEGER NOT NULL, `lastSyncedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`spotifyId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `spotify_playlist_items` (`playlistId` TEXT NOT NULL, " +
                        "`position` INTEGER NOT NULL, `spotifyTrackId` TEXT NOT NULL, `addedAt` TEXT, " +
                        "PRIMARY KEY(`playlistId`, `position`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_spotify_playlist_items_playlistId` ON `spotify_playlist_items` (`playlistId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_spotify_playlist_items_spotifyTrackId` ON `spotify_playlist_items` (`spotifyTrackId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `spotify_collections` (`kind` TEXT NOT NULL, " +
                        "`spotifyId` TEXT NOT NULL, `name` TEXT NOT NULL, `subtitle` TEXT NOT NULL, " +
                        "`imageUrl` TEXT, `addedAt` TEXT, `position` INTEGER NOT NULL, " +
                        "`matchState` TEXT NOT NULL, `catalogId` INTEGER, `lastSyncedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`kind`, `spotifyId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_spotify_collections_kind` ON `spotify_collections` (`kind`)")
            }
        }

        /**
         * v27 → v28: the one-shot Spotify importer. Source columns on the
         * sync tables (login sync vs export-file import) and the import
         * record table whose file hash makes re-importing the identical
         * export a recognised no-op.
         */
        val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `spotify_tracks` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'sync'",
                )
                db.execSQL(
                    "ALTER TABLE `spotify_playlists` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'sync'",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `spotify_imports` (`fileHash` TEXT NOT NULL, " +
                        "`fileName` TEXT NOT NULL, `format` TEXT NOT NULL, " +
                        "`importedAt` INTEGER NOT NULL, `likedSongs` INTEGER NOT NULL, " +
                        "`playlists` INTEGER NOT NULL, `playlistTracks` INTEGER NOT NULL, " +
                        "`savedAlbums` INTEGER NOT NULL, `followedArtists` INTEGER NOT NULL, " +
                        "`uniqueTracks` INTEGER NOT NULL, `matchedTracks` INTEGER NOT NULL, " +
                        "`ambiguousTracks` INTEGER NOT NULL, `unmatchedTracks` INTEGER NOT NULL, " +
                        "`skipped` INTEGER NOT NULL, PRIMARY KEY(`fileHash`))",
                )
            }
        }

        /**
         * v28 → v29: a play keeps how much of it was heard. Plays were written
         * when a song started, with its whole length, so skipping through a
         * queue added minutes a tap; the old ones are measured here by when
         * the next song started. The view's text must be the one Room makes
         * for CountedPlay, or it refuses the database (HeardPlaysMigrationTest).
         */
        val MIGRATION_28_29 = object : Migration(28, 29) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `play_events` ADD COLUMN `heardSeconds` INTEGER")
                db.execSQL(tf.monochrome.android.data.db.dao.MEASURE_OLD_PLAYS)
                db.execSQL(
                    "CREATE VIEW `counted_plays` AS SELECT rowId, trackId, title, duration, " +
                        "COALESCE(heardSeconds, duration) AS listenedSeconds, artistId, artistName, albumId, " +
                        "albumTitle, albumCover, audioQuality, source, playedAt FROM play_events " +
                        "WHERE heardSeconds IS NULL OR duration <= 0 OR heardSeconds >= MIN(duration / 2, 240)",
                )
            }
        }

        /** The UPDATE that moves [table]'s YouTube and SoundCloud [column] into SCXYT_ID_BASE's range. */
        internal fun scxytIdMove(table: String, column: String): String {
            val base = tf.monochrome.android.domain.model.SCXYT_ID_BASE
            return "UPDATE `$table` SET `$column` = $base + (`$column` & 4294967295) " +
                "WHERE `source` IN ('youtube', 'soundcloud') AND " +
                "(`$column` < $base OR `$column` >= ${base + (1L shl 32)})"
        }
    }
}
