package fool.akza.foto.data

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import fool.akza.foto.R
import fool.akza.foto.data.similarity.GroupFolders
import fool.akza.foto.data.similarity.SimilarityAlgorithm
import fool.akza.foto.data.similarity.SimilaritySensitivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How the gallery orders media within folders and folders themselves. */
enum class MediaSort(@StringRes val labelRes: Int) {
    DATE_NEWEST(R.string.sort_newest),
    DATE_OLDEST(R.string.sort_oldest),
    NAME_ASC(R.string.sort_name_asc),
    NAME_DESC(R.string.sort_name_desc),
}

/** Thumbnail grid density: the minimum tile width in dp. */
enum class GridSize(@StringRes val labelRes: Int, val minTileDp: Int) {
    SMALL(R.string.grid_small, 80),
    MEDIUM(R.string.grid_medium, 112),
    LARGE(R.string.grid_large, 144),
}

/**
 * Edge the multi-select actions sit on. Sides keep the actions inside the
 * thumb's reach in one-handed use; [BOTTOM] is the original full-width bar.
 */
enum class SelectionActionPlacement(@StringRes val labelRes: Int) {
    RIGHT(R.string.selection_placement_right),
    LEFT(R.string.selection_placement_left),
    BOTTOM(R.string.selection_placement_bottom),
}

data class AppSettings(
    val respectNoMedia: Boolean = true,
    val requireExplicit: Boolean = false,
    val selectedTreeUris: List<String> = emptyList(),
    val preferHighRefreshRate: Boolean = true,
    val confirmBeforeDelete: Boolean = true,
    val loopVideos: Boolean = false,
    val sortOrder: MediaSort = MediaSort.DATE_NEWEST,
    val gridSize: GridSize = GridSize.MEDIUM,
    val selectionActionPlacement: SelectionActionPlacement = SelectionActionPlacement.RIGHT,
    /** Whether the first-run tutorial has been completed or skipped. */
    val tutorialSeen: Boolean = false,
    /** Whether per-item viewing time is recorded locally for Insights. */
    val attentionTracking: Boolean = true,
    /** Whether Share actions are offered in the viewer and selection bar. */
    val allowSharing: Boolean = true,
    /** Whether shared photos are rewritten without EXIF/GPS/XMP/PNG text. */
    val stripShareMetadata: Boolean = true,
    /** Whether the (optional) photo-location permission was already requested.
     * Asking once keeps a denial from turning into a dialog on every launch. */
    val photoLocationAsked: Boolean = false,
    /** Which perceptual hash the similarity index compares photos with. */
    val similarityAlgorithm: SimilarityAlgorithm = SimilarityAlgorithm.PHASH,
    /** How many differing hash bits still count as the same photo. */
    val similaritySensitivity: SimilaritySensitivity = SimilaritySensitivity.BALANCED,
    /** Whether photo hashes are computed in the background at all. */
    val similarityIndexing: Boolean = true,
    /**
     * Folder prefix that grouped similar photos are moved into ("<prefix>-N").
     * Naming only: the grouping mechanism is the marker file inside the created
     * folder, so the prefix never filters anything.
     */
    val similarityGroupFolderPrefix: String = GroupFolders.DefaultPrefix,
    /**
     * Canonical directory path the group folder is created in ("" = beside the
     * group's best photo, the legacy default). Remembered across moves so a
     * group spanning several directories lands somewhere predictable.
     */
    val similarityGroupDestination: String = "",
)

object SettingsRepository {
    private const val PREFS = "foto_settings"
    private const val KEY_RESPECT_NO_MEDIA = "respect_no_media"
    private const val KEY_REQUIRE_EXPLICIT = "require_explicit"
    private const val KEY_TREE_URIS = "tree_uris"
    private const val KEY_PREFER_HIGH_REFRESH_RATE = "prefer_high_refresh_rate"
    private const val KEY_CONFIRM_BEFORE_DELETE = "confirm_before_delete"
    private const val KEY_LOOP_VIDEOS = "loop_videos"
    private const val KEY_SORT_ORDER = "sort_order"
    private const val KEY_GRID_SIZE = "grid_size"
    private const val KEY_SELECTION_ACTION_PLACEMENT = "selection_action_placement"
    private const val KEY_TUTORIAL_SEEN = "tutorial_seen"
    private const val KEY_ATTENTION_TRACKING = "attention_tracking"
    private const val KEY_ALLOW_SHARING = "allow_sharing"
    private const val KEY_STRIP_SHARE_METADATA = "strip_share_metadata"
    private const val KEY_PHOTO_LOCATION_ASKED = "photo_location_asked"
    private const val KEY_SIMILARITY_ALGORITHM = "similarity_algorithm"
    private const val KEY_SIMILARITY_SENSITIVITY = "similarity_sensitivity"
    private const val KEY_SIMILARITY_INDEXING = "similarity_indexing"
    private const val KEY_SIMILARITY_GROUP_PREFIX = "similarity_group_prefix"
    private const val KEY_SIMILARITY_GROUP_DESTINATION = "similarity_group_destination"
    private const val KEY_GROUP_TREE_URIS = "group_tree_uris"

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _settings.value = AppSettings(
            respectNoMedia = prefs.getBoolean(KEY_RESPECT_NO_MEDIA, true),
            requireExplicit = prefs.getBoolean(KEY_REQUIRE_EXPLICIT, false),
            selectedTreeUris = prefs.getString(KEY_TREE_URIS, "")?.split("\n").orEmpty()
                .filter { it.isNotBlank() },
            preferHighRefreshRate = prefs.getBoolean(KEY_PREFER_HIGH_REFRESH_RATE, true),
            confirmBeforeDelete = prefs.getBoolean(KEY_CONFIRM_BEFORE_DELETE, true),
            loopVideos = prefs.getBoolean(KEY_LOOP_VIDEOS, false),
            sortOrder = runCatching {
                MediaSort.valueOf(prefs.getString(KEY_SORT_ORDER, null) ?: MediaSort.DATE_NEWEST.name)
            }.getOrDefault(MediaSort.DATE_NEWEST),
            gridSize = runCatching {
                GridSize.valueOf(prefs.getString(KEY_GRID_SIZE, null) ?: GridSize.MEDIUM.name)
            }.getOrDefault(GridSize.MEDIUM),
            selectionActionPlacement = runCatching {
                SelectionActionPlacement.valueOf(
                    prefs.getString(KEY_SELECTION_ACTION_PLACEMENT, null)
                        ?: SelectionActionPlacement.RIGHT.name,
                )
            }.getOrDefault(SelectionActionPlacement.RIGHT),
            tutorialSeen = prefs.getBoolean(KEY_TUTORIAL_SEEN, false),
            attentionTracking = prefs.getBoolean(KEY_ATTENTION_TRACKING, true),
            allowSharing = prefs.getBoolean(KEY_ALLOW_SHARING, true),
            stripShareMetadata = prefs.getBoolean(KEY_STRIP_SHARE_METADATA, true),
            photoLocationAsked = prefs.getBoolean(KEY_PHOTO_LOCATION_ASKED, false),
            similarityAlgorithm = runCatching {
                SimilarityAlgorithm.valueOf(
                    prefs.getString(KEY_SIMILARITY_ALGORITHM, null)
                        ?: SimilarityAlgorithm.PHASH.name,
                )
            }.getOrDefault(SimilarityAlgorithm.PHASH),
            similaritySensitivity = runCatching {
                SimilaritySensitivity.valueOf(
                    prefs.getString(KEY_SIMILARITY_SENSITIVITY, null)
                        ?: SimilaritySensitivity.BALANCED.name,
                )
            }.getOrDefault(SimilaritySensitivity.BALANCED),
            similarityIndexing = prefs.getBoolean(KEY_SIMILARITY_INDEXING, true),
            similarityGroupFolderPrefix = prefs.getString(KEY_SIMILARITY_GROUP_PREFIX, null)
                ?.trim()
                ?.takeIf { GroupFolders.validate(it) == null } ?: GroupFolders.DefaultPrefix,
            similarityGroupDestination = prefs.getString(KEY_SIMILARITY_GROUP_DESTINATION, null)
                ?.trim()
                ?.trim('/')
                .orEmpty(),
        )
    }

    /** Persists a boolean and applies [transform] to the in-memory settings. */
    private fun setBoolean(key: String, value: Boolean, transform: (AppSettings) -> AppSettings) {
        prefs.edit().putBoolean(key, value).apply()
        _settings.value = transform(_settings.value)
    }

    /** Persists a string and applies [transform] to the in-memory settings. */
    private fun setString(key: String, value: String, transform: (AppSettings) -> AppSettings) {
        prefs.edit().putString(key, value).apply()
        _settings.value = transform(_settings.value)
    }

    fun setRespectNoMedia(value: Boolean) {
        setBoolean(KEY_RESPECT_NO_MEDIA, value) { it.copy(respectNoMedia = value) }
    }

    fun setRequireExplicit(value: Boolean) {
        setBoolean(KEY_REQUIRE_EXPLICIT, value) { it.copy(requireExplicit = value) }
    }

    fun setPreferHighRefreshRate(value: Boolean) {
        setBoolean(KEY_PREFER_HIGH_REFRESH_RATE, value) { it.copy(preferHighRefreshRate = value) }
    }

    fun setConfirmBeforeDelete(value: Boolean) {
        setBoolean(KEY_CONFIRM_BEFORE_DELETE, value) { it.copy(confirmBeforeDelete = value) }
    }

    fun setLoopVideos(value: Boolean) {
        setBoolean(KEY_LOOP_VIDEOS, value) { it.copy(loopVideos = value) }
    }

    fun setSortOrder(value: MediaSort) {
        setString(KEY_SORT_ORDER, value.name) { it.copy(sortOrder = value) }
    }

    fun setGridSize(value: GridSize) {
        setString(KEY_GRID_SIZE, value.name) { it.copy(gridSize = value) }
    }

    fun setSelectionActionPlacement(value: SelectionActionPlacement) {
        setString(KEY_SELECTION_ACTION_PLACEMENT, value.name) {
            it.copy(selectionActionPlacement = value)
        }
    }

    fun setTutorialSeen(value: Boolean) {
        setBoolean(KEY_TUTORIAL_SEEN, value) { it.copy(tutorialSeen = value) }
    }

    fun setAttentionTracking(value: Boolean) {
        setBoolean(KEY_ATTENTION_TRACKING, value) { it.copy(attentionTracking = value) }
    }

    fun setAllowSharing(value: Boolean) {
        setBoolean(KEY_ALLOW_SHARING, value) { it.copy(allowSharing = value) }
    }

    fun setStripShareMetadata(value: Boolean) {
        setBoolean(KEY_STRIP_SHARE_METADATA, value) { it.copy(stripShareMetadata = value) }
    }

    fun setPhotoLocationAsked(value: Boolean) {
        setBoolean(KEY_PHOTO_LOCATION_ASKED, value) { it.copy(photoLocationAsked = value) }
    }

    fun setSimilarityAlgorithm(value: SimilarityAlgorithm) {
        setString(KEY_SIMILARITY_ALGORITHM, value.name) { it.copy(similarityAlgorithm = value) }
    }

    fun setSimilaritySensitivity(value: SimilaritySensitivity) {
        setString(KEY_SIMILARITY_SENSITIVITY, value.name) {
            it.copy(similaritySensitivity = value)
        }
    }

    fun setSimilarityIndexing(value: Boolean) {
        setBoolean(KEY_SIMILARITY_INDEXING, value) { it.copy(similarityIndexing = value) }
    }

    /**
     * Persists the group-folder prefix. Refuses invalid names (see
     * [GroupFolders.validate]) so a bad value can never reach the similarity
     * filter; the caller reports the refusal instead of silently storing it.
     */
    fun setSimilarityGroupFolderPrefix(value: String): Boolean {
        val prefix = value.trim()
        if (GroupFolders.validate(prefix) != null) return false
        setString(KEY_SIMILARITY_GROUP_PREFIX, prefix) {
            it.copy(similarityGroupFolderPrefix = prefix)
        }
        return true
    }

    /**
     * Remembers the folder new similarity groups are created in. An empty
     * value restores the legacy "beside the group's photos" placement. The
     * path is stored as the canonical, slash-trimmed form so a stale trailing
     * slash can never fork it into a second destination.
     */
    fun setSimilarityGroupDestination(value: String) {
        val dir = value.trim().trim('/')
        if (dir == _settings.value.similarityGroupDestination) return
        setString(KEY_SIMILARITY_GROUP_DESTINATION, dir) {
            it.copy(similarityGroupDestination = dir)
        }
    }

    fun addTreeUri(uri: String) {
        val current = _settings.value.selectedTreeUris
        if (uri in current) return
        val updated = current + uri
        setString(KEY_TREE_URIS, updated.joinToString("\n")) { it.copy(selectedTreeUris = updated) }
    }

    /**
     * Persisted SAF tree grants given specifically for grouping, so moves into
     * "<prefix>-N" folders run through the document provider without the
     * system's per-action write consent. An access record, not a setting: the
     * user grants once per folder and never sees a system prompt for it again.
     */
    fun groupTreeUris(): List<String> =
        prefs.getString(KEY_GROUP_TREE_URIS, "")?.split("\n").orEmpty()
            .filter { it.isNotBlank() }

    fun addGroupTreeUri(uri: String) {
        val current = groupTreeUris()
        if (uri in current) return
        prefs.edit()
            .putString(KEY_GROUP_TREE_URIS, (current + uri).joinToString("\n"))
            .apply()
    }

    fun removeTreeUri(uri: String) {
        val updated = _settings.value.selectedTreeUris.filterNot { it == uri }
        setString(KEY_TREE_URIS, updated.joinToString("\n")) { it.copy(selectedTreeUris = updated) }
    }
}
