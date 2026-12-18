package com.beatflow.game.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.beatflow.game.BeatflowApp
import com.beatflow.game.R
import com.beatflow.game.ai.AudioAnalysisPipeline
import com.beatflow.game.databinding.ActivityLibraryBinding
import com.beatflow.game.databinding.ItemTrackBinding
import com.beatflow.game.model.AnalysisSource
import com.beatflow.game.model.AnalysisStatus
import com.beatflow.game.model.SongTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

class LibraryActivity : AppCompatActivity() {

    private enum class SortMode { TITLE, ARTIST, DURATION, RECENT }

    private lateinit var binding: ActivityLibraryBinding
    private val adapter = TrackAdapter()
    private var allTracks: List<SongTrack> = emptyList()
    private var currentSort = SortMode.TITLE
    private var searchQuery = ""
    private var analysisJob: Job? = null

    private val pickAudioFile =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                lifecycleScope.launch {
                    uris.forEach { uri ->
                        runCatching {
                            contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                        importSingleUri(uri)
                    }
                    reloadTracks()
                }
            }
        }

    private val pickAudioFolder =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
            if (treeUri != null) {
                lifecycleScope.launch {
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            treeUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    scanDocumentTree(treeUri)
                    reloadTracks()
                }
            }
        }

    private val requestAudioPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                scanMediaStore()
            } else {
                Toast.makeText(this, "Audio permission denied. Use ADD FILE or ADD FOLDER.", Toast.LENGTH_LONG).show()
            }
        }

    override fun attachBaseContext(newBase: Context) {
        val lang = runCatching { BeatflowApp.instance.settingsStore.load().languageCode }.getOrDefault("en")
        super.attachBaseContext(UiHelpers.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLibraryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelpers.enableImmersiveLandscape(this)

        binding.rvTracks.layoutManager = LinearLayoutManager(this)
        binding.rvTracks.adapter = adapter

        binding.btnBack.setOnClickListener { finish() }
        binding.btnAddFile.setOnClickListener {
            pickAudioFile.launch(arrayOf("audio/mpeg", "audio/wav", "audio/x-wav", "audio/flac", "audio/mp4", "audio/*"))
        }
        binding.btnAddFolder.setOnClickListener {
            pickAudioFolder.launch(null)
        }
        binding.btnScanDevice.setOnClickListener { checkPermissionAndScan() }

        binding.btnSortTitle.setOnClickListener { setSort(SortMode.TITLE) }
        binding.btnSortArtist.setOnClickListener { setSort(SortMode.ARTIST) }
        binding.btnSortDuration.setOnClickListener { setSort(SortMode.DURATION) }
        binding.btnSortRecent.setOnClickListener { setSort(SortMode.RECENT) }

        binding.btnCancelAnalysis.setOnClickListener {
            analysisJob?.cancel()
            binding.analysisOverlay.visibility = View.GONE
        }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim() ?: ""
                applyFilterAndSort()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    override fun onResume() {
        super.onResume()
        UiHelpers.enableImmersiveLandscape(this)
        reloadTracks()
    }

    private fun checkPermissionAndScan() {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            scanMediaStore()
        } else {
            requestAudioPermission.launch(perm)
        }
    }

    private fun scanMediaStore() {
        lifecycleScope.launch(Dispatchers.IO) {
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.SIZE
            )
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 5000"
            val db = BeatflowApp.instance.database
            contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                "${MediaStore.Audio.Media.TITLE} ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(idCol)
                    val contentUri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId.toString())
                    val albumId = cursor.getLong(albumCol)
                    val albumArtUri = "content://media/external/audio/albumart/$albumId"
                    db.upsertTrack(
                        SongTrack(
                            id = hashId(contentUri.toString()),
                            uriString = contentUri.toString(),
                            title = cursor.getString(titleCol) ?: "Unknown Title",
                            artist = cursor.getString(artistCol) ?: "Unknown Artist",
                            durationMs = cursor.getLong(durCol),
                            albumArtUri = albumArtUri,
                            mimeType = cursor.getString(mimeCol) ?: "audio/*",
                            fileSizeBytes = cursor.getLong(sizeCol)
                        )
                    )
                }
            }
            withContext(Dispatchers.Main) { reloadTracks() }
        }
    }

    private suspend fun scanDocumentTree(treeUri: Uri) = withContext(Dispatchers.IO) {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val childId = c.getString(0)
                val mime = c.getString(2) ?: ""
                if (mime.startsWith("audio/")) {
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    importSingleUri(childUri)
                }
            }
        }
    }

    private suspend fun importSingleUri(uri: Uri) = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this@LibraryActivity, uri)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
                ?: "Local Track"
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: "Local Artist"
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                ?: contentResolver.getType(uri) ?: "audio/*"

            BeatflowApp.instance.database.upsertTrack(
                SongTrack(
                    id = hashId(uri.toString()),
                    uriString = uri.toString(),
                    title = title,
                    artist = artist,
                    durationMs = durationMs,
                    mimeType = mime
                )
            )
        } catch (_: Exception) {
            // Gracefully ignore unreadable or unsupported files
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun reloadTracks() {
        allTracks = BeatflowApp.instance.database.getAllTracks()
        applyFilterAndSort()
    }

    private fun setSort(mode: SortMode) {
        currentSort = mode
        val buttons = listOf(
            SortMode.TITLE to binding.btnSortTitle,
            SortMode.ARTIST to binding.btnSortArtist,
            SortMode.DURATION to binding.btnSortDuration,
            SortMode.RECENT to binding.btnSortRecent
        )
        for ((m, btn) in buttons) {
            val active = m == mode
            btn.setBackgroundResource(if (active) R.drawable.bg_chip_selected else R.drawable.bg_chip_normal)
            btn.setTextColor(ContextCompat.getColor(this, if (active) R.color.accent_cyan else R.color.text_secondary))
        }
        applyFilterAndSort()
    }

    private fun applyFilterAndSort() {
        val filtered = if (searchQuery.isEmpty()) {
            allTracks
        } else {
            val q = searchQuery.lowercase()
            allTracks.filter {
                it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)
            }
        }
        val sorted = when (currentSort) {
            SortMode.TITLE -> filtered.sortedBy { it.title.lowercase() }
            SortMode.ARTIST -> filtered.sortedBy { it.artist.lowercase() }
            SortMode.DURATION -> filtered.sortedByDescending { it.durationMs }
            SortMode.RECENT -> filtered.sortedByDescending { it.lastPlayedMs }
        }
        adapter.submit(sorted)
        binding.tvEmptyLibrary.visibility = if (sorted.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun startAnalysis(track: SongTrack) {
        analysisJob?.cancel()
        binding.analysisOverlay.visibility = View.VISIBLE
        binding.pbAnalysis.progress = 0
        binding.tvAnalysisStage.text = getString(R.string.library_analyzing)

        analysisJob = lifecycleScope.launch {
            val app = BeatflowApp.instance
            app.database.updateTrackAnalysis(track.id, AnalysisStatus.ANALYZING, 0f, "")
            try {
                val pipeline = AudioAnalysisPipeline(this@LibraryActivity)
                val result = pipeline.analyze(track) { stage, progress ->
                    runOnUiThread {
                        binding.tvAnalysisStage.text = "$stage (${(progress * 100).toInt()}%)"
                        binding.pbAnalysis.progress = (progress * 100).toInt()
                    }
                }
                app.cacheStore.saveAnalysis(result)
                val status = if (result.analysisSource == AnalysisSource.AI_ONNX_BEAT_THIS) {
                    AnalysisStatus.AI_READY
                } else {
                    AnalysisStatus.DSP_READY
                }
                app.database.updateTrackAnalysis(
                    trackId = track.id,
                    status = status,
                    bpm = result.averageBpm,
                    source = result.analysisSource.displayLabel
                )
                app.settingsStore.setLastSelectedTrackId(track.id)
                binding.analysisOverlay.visibility = View.GONE
                reloadTracks()
                openSongConfig(track.id)
            } catch (_: kotlinx.coroutines.CancellationException) {
                app.database.updateTrackAnalysis(track.id, AnalysisStatus.PENDING, 0f, "")
                binding.analysisOverlay.visibility = View.GONE
                reloadTracks()
            } catch (e: Exception) {
                app.database.updateTrackAnalysis(track.id, AnalysisStatus.ERROR, 0f, e.message ?: "Error")
                binding.analysisOverlay.visibility = View.GONE
                Toast.makeText(
                    this@LibraryActivity,
                    "Analysis failed: ${e.message ?: "Unsupported audio format"}",
                    Toast.LENGTH_LONG
                ).show()
                reloadTracks()
            }
        }
    }

    private fun openSongConfig(trackId: String) {
        BeatflowApp.instance.settingsStore.setLastSelectedTrackId(trackId)
        startActivity(Intent(this, SongConfigActivity::class.java).apply {
            putExtra(SongConfigActivity.EXTRA_TRACK_ID, trackId)
        })
    }

    private fun hashId(raw: String): String {
        val md = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return md.take(10).joinToString("") { "%02x".format(it) }
    }

    private inner class TrackAdapter : RecyclerView.Adapter<TrackAdapter.VH>() {
        private var items: List<SongTrack> = emptyList()

        fun submit(newItems: List<SongTrack>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemTrackBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val track = items[position]
            val b = holder.binding
            b.tvTitle.text = track.title
            b.tvArtist.text = track.artist
            b.tvDuration.text = track.formattedDuration()
            b.tvBpm.text = if (track.estimatedBpm > 0f) "${track.estimatedBpm.toInt()} BPM" else "-- BPM"

            val statusText = when (track.analysisStatus) {
                AnalysisStatus.PENDING -> getString(R.string.status_pending)
                AnalysisStatus.ANALYZING -> getString(R.string.status_analyzing)
                AnalysisStatus.AI_READY -> getString(R.string.status_ai_ready)
                AnalysisStatus.DSP_READY -> getString(R.string.status_dsp_ready)
                AnalysisStatus.EDITED -> getString(R.string.status_edited)
                AnalysisStatus.ERROR -> getString(R.string.status_error)
            }
            b.tvStatus.text = statusText

            val isReady = track.analysisStatus == AnalysisStatus.AI_READY ||
                track.analysisStatus == AnalysisStatus.DSP_READY ||
                track.analysisStatus == AnalysisStatus.EDITED
            b.btnAction.text = if (isReady) getString(R.string.action_play) else getString(R.string.library_analyze)
            b.btnAction.setOnClickListener {
                if (isReady) openSongConfig(track.id) else startAnalysis(track)
            }
            b.root.setOnClickListener {
                if (isReady) openSongConfig(track.id) else startAnalysis(track)
            }

            if (track.albumArtUri != null) {
                runCatching { b.ivAlbumArt.setImageURI(Uri.parse(track.albumArtUri)) }
            } else {
                b.ivAlbumArt.setImageDrawable(null)
            }
        }

        override fun getItemCount(): Int = items.size

        inner class VH(val binding: ItemTrackBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
