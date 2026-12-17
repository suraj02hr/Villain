package com.example.messaging

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Point
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.automation.ExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class GallerySaveOutcome(
    val success: Boolean,
    val title: String,
    val detail: String,
    val savedUri: Uri? = null,
    val savedCandidate: WhatsAppMediaCandidate? = null
)

data class MediaSearchOutcome(
    val items: List<WhatsAppMediaCandidate>,
    val folderLinked: Boolean,
    val filterSummary: String
)

/**
 * Play-compliant WhatsApp Status & Photo/Video manager.
 * - Uses official WhatsApp intents/deep-links, zero-permission Android Photo Picker,
 *   Storage Access Framework (persisted user-selected WhatsApp Media folder), and verified MediaStore Gallery writes.
 * - Never fabricates sender attribution for local storage files, never abuses AccessibilityService,
 *   and never reports a file downloaded/liked/reacted unless verified.
 */
class WhatsAppStatusAndMediaManager(private val context: Context) {

    fun resolveWhatsAppPackage(): String? {
        val pm = context.packageManager
        val candidates = listOf("com.whatsapp", "com.whatsapp.w4b")
        return candidates.firstOrNull { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
        }
    }

    fun checkWhatsAppPermission(permittedPackages: Set<String>): ExecutionResult? {
        val waPkg = resolveWhatsAppPackage()
            ?: return ExecutionResult(
                success = false,
                title = "WhatsApp is not installed",
                detail = "Install WhatsApp to use WhatsApp Status and Media commands."
            )
        if (waPkg !in permittedPackages) {
            return ExecutionResult(
                success = false,
                title = "Permission required for WhatsApp",
                detail = "Grant permission to WhatsApp (green tick in Apps) before Nexus can open it.",
                blockedPackageName = waPkg,
                blockedAppLabel = "WhatsApp"
            )
        }
        return null
    }

    fun executeStatusAction(
        action: WhatsAppStatusAction,
        resolvedContactName: String?,
        emoji: String?,
        permittedPackages: Set<String>
    ): ExecutionResult {
        checkWhatsAppPermission(permittedPackages)?.let { return it }
        val waPkg = resolveWhatsAppPackage()!!

        if (action == WhatsAppStatusAction.REACT_STATUS && !emoji.isNullOrBlank()) {
            copyToClipboard("WhatsApp Status Reaction", emoji)
        }

        val launchOutcome = launchWhatsAppUpdatesOrMain(waPkg)
        val openedMainOnly = launchOutcome.second

        return when (action) {
            WhatsAppStatusAction.OPEN_UPDATES -> {
                if (!launchOutcome.first) {
                    ExecutionResult(false, "Unable to open WhatsApp", "Could not launch WhatsApp on this device.")
                } else if (openedMainOnly) {
                    ExecutionResult(
                        success = true,
                        title = "WhatsApp opened (Updates tab next)",
                        detail = "WhatsApp was launched. Tap the Updates tab to view Statuses (WhatsApp does not expose a guaranteed public deep-link directly to Updates on all builds)."
                    )
                } else {
                    ExecutionResult(
                        success = true,
                        title = "Opened WhatsApp Updates",
                        detail = "Opened WhatsApp Status / Updates screen."
                    )
                }
            }

            WhatsAppStatusAction.OPEN_CONTACT_STATUS -> {
                val contactLabel = resolvedContactName ?: "the contact"
                ExecutionResult(
                    success = launchOutcome.first,
                    title = "Opened WhatsApp for $contactLabel's status",
                    detail = "Verified contact $contactLabel. WhatsApp does not expose an external API to jump directly into a specific contact's Status — open the Updates tab and tap $contactLabel's Status manually."
                )
            }

            WhatsAppStatusAction.LIKE_STATUS -> {
                val targetDesc = resolvedContactName?.let { "$it's status" } ?: "the current status"
                ExecutionResult(
                    success = false,
                    title = "Manual tap needed to Like status",
                    detail = "WhatsApp does not provide an API for other apps to tap Status Likes automatically. Opened WhatsApp — view $targetDesc and tap the Heart button manually."
                )
            }

            WhatsAppStatusAction.REACT_STATUS -> {
                val chosenEmoji = emoji ?: "❤️"
                val targetDesc = resolvedContactName?.let { "$it's status" } ?: "the Status"
                ExecutionResult(
                    success = false,
                    title = "Emoji $chosenEmoji copied — react manually",
                    detail = "WhatsApp does not allow third-party apps to send Status reactions automatically. Copied $chosenEmoji to clipboard — swipe up on $targetDesc in WhatsApp to react."
                )
            }

            WhatsAppStatusAction.NEXT_STATUS -> ExecutionResult(
                success = false,
                title = "Tap right edge in WhatsApp for Next",
                detail = "WhatsApp does not expose a public API to advance Statuses from another app. Tap the right side of the Status screen in WhatsApp."
            )

            WhatsAppStatusAction.PREVIOUS_STATUS -> ExecutionResult(
                success = false,
                title = "Tap left edge in WhatsApp for Previous",
                detail = "WhatsApp does not expose a public API to rewind Statuses from another app. Tap the left side of the Status screen in WhatsApp."
            )
        }
    }

    fun openWhatsAppChatMedia(
        contactName: String,
        phoneNumber: String,
        permittedPackages: Set<String>
    ): ExecutionResult {
        checkWhatsAppPermission(permittedPackages)?.let { return it }
        val waPkg = resolveWhatsAppPackage()!!
        val cleanDigits = phoneNumber.replace(Regex("[^0-9+]"), "")
        val waDigits = cleanDigits.removePrefix("+")

        val directIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("whatsapp://send?phone=$waDigits")
        ).apply {
            setPackage(waPkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val launched = runCatching { context.startActivity(directIntent) }.isSuccess ||
            runCatching {
                val webWaIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://api.whatsapp.com/send?phone=$waDigits")
                ).apply {
                    setPackage(waPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(webWaIntent)
            }.isSuccess

        return if (launched) {
            ExecutionResult(
                success = true,
                title = "Opened $contactName's WhatsApp chat",
                detail = "Tap \"$contactName\" at the top → \"Media, links, and docs\" to see all photos and videos exchanged with $contactName."
            )
        } else {
            ExecutionResult(
                success = false,
                title = "Could not open chat for $contactName",
                detail = "Open WhatsApp directly and search $contactName → Media, links, and docs."
            )
        }
    }

    fun hasValidLinkedMediaFolder(folderUriString: String?): Boolean {
        if (folderUriString.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(folderUriString) }.getOrNull() ?: return false
        return context.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri == uri && perm.isReadPermission
        }
    }

    suspend fun searchLinkedFolderMedia(
        folderUriString: String?,
        mediaType: WhatsAppMediaType,
        dateHint: String?,
        relativeDateDays: Int?,
        maxItems: Int = 18
    ): MediaSearchOutcome = withContext(Dispatchers.IO) {
        if (!hasValidLinkedMediaFolder(folderUriString)) {
            return@withContext MediaSearchOutcome(
                items = emptyList(),
                folderLinked = false,
                filterSummary = "No WhatsApp Media folder linked yet"
            )
        }
        val treeUri = Uri.parse(folderUriString!!)
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val collected = mutableListOf<WhatsAppMediaCandidate>()

        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(treeDocId to 0)
        val visited = HashSet<String>()

        while (queue.isNotEmpty() && collected.size < 250) {
            val (parentDocId, depth) = queue.removeFirst()
            if (!visited.add(parentDocId)) continue

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE
            )

            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                    while (cursor.moveToNext() && collected.size < 250) {
                        val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val lastMod = if (modIdx >= 0) cursor.getLong(modIdx) else 0L
                        val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < 2 && !name.equals(".Statuses", ignoreCase = true) && !name.equals("Sent", ignoreCase = true)) {
                                queue.add(docId to (depth + 1))
                            }
                            continue
                        }

                        val resolvedType = detectMediaType(mime, name) ?: continue
                        if (mediaType != WhatsAppMediaType.ANY && resolvedType != mediaType) continue

                        val effectiveTime = resolveEffectiveTimestamp(name, lastMod)
                        if (!matchesDateFilter(effectiveTime, name, dateHint, relativeDateDays)) continue

                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        collected.add(
                            WhatsAppMediaCandidate(
                                uriString = docUri.toString(),
                                displayName = name.ifBlank { "WhatsApp ${resolvedType.label}" },
                                mimeType = normalizeMimeType(mime, resolvedType, name),
                                mediaType = resolvedType,
                                timestampMillis = effectiveTime,
                                sizeBytes = size,
                                sourceLabel = "WhatsApp Folder"
                            )
                        )
                    }
                }
            }
        }

        val sorted = collected
            .sortedByDescending { it.timestampMillis }
            .take(maxItems)

        val filterDesc = buildList {
            add(mediaType.label)
            if (!dateHint.isNullOrBlank()) add(dateHint)
        }.joinToString(" • ")

        MediaSearchOutcome(
            items = sorted,
            folderLinked = true,
            filterSummary = filterDesc
        )
    }

    suspend fun inspectPickedUri(uri: Uri): WhatsAppMediaCandidate? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val rawMime = resolver.getType(uri).orEmpty()
        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected Media"
        var sizeBytes = 0L

        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    }
                    if (sizeIdx >= 0) {
                        sizeBytes = c.getLong(sizeIdx)
                    }
                }
            }
        }

        val resolvedType = detectMediaType(rawMime, displayName) ?: WhatsAppMediaType.PHOTO
        val safeMime = normalizeMimeType(rawMime, resolvedType, displayName)
        WhatsAppMediaCandidate(
            uriString = uri.toString(),
            displayName = displayName,
            mimeType = safeMime,
            mediaType = resolvedType,
            timestampMillis = System.currentTimeMillis(),
            sizeBytes = sizeBytes,
            sourceLabel = "Photo Picker"
        )
    }

    suspend fun queryNexusSavedGalleryItems(
        mediaType: WhatsAppMediaType,
        limit: Int = 12
    ): List<WhatsAppMediaCandidate> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext emptyList()
        val resolver = context.contentResolver
        val results = mutableListOf<WhatsAppMediaCandidate>()

        fun queryCollection(collectionUri: Uri, targetType: WhatsAppMediaType) {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.RELATIVE_PATH
            )
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            val args = arrayOf("%Nexus WhatsApp%")
            val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            runCatching {
                resolver.query(collectionUri, projection, selection, args, sortOrder)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                    val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                    val dateIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                    val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    while (cursor.moveToNext() && results.size < limit) {
                        val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else "Saved ${targetType.label}"
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val addedSec = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                        val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                        val contentUri = Uri.withAppendedPath(collectionUri, id.toString())
                        results.add(
                            WhatsAppMediaCandidate(
                                uriString = contentUri.toString(),
                                displayName = name,
                                mimeType = normalizeMimeType(mime, targetType, name),
                                mediaType = targetType,
                                timestampMillis = if (addedSec > 0) addedSec * 1000L else System.currentTimeMillis(),
                                sizeBytes = size,
                                sourceLabel = "Saved Gallery"
                            )
                        )
                    }
                }
            }
        }

        if (mediaType == WhatsAppMediaType.PHOTO || mediaType == WhatsAppMediaType.ANY) {
            queryCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, WhatsAppMediaType.PHOTO)
        }
        if (mediaType == WhatsAppMediaType.VIDEO || mediaType == WhatsAppMediaType.ANY) {
            queryCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, WhatsAppMediaType.VIDEO)
        }
        results.sortedByDescending { it.timestampMillis }.take(limit)
    }

    suspend fun saveMediaToGallery(candidate: WhatsAppMediaCandidate): GallerySaveOutcome = withContext(Dispatchers.IO) {
        val sourceUri = runCatching { Uri.parse(candidate.uriString) }.getOrNull()
            ?: return@withContext GallerySaveOutcome(
                success = false,
                title = "Invalid media source",
                detail = "Could not read the selected file URI."
            )

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext GallerySaveOutcome(
                success = false,
                title = "Gallery save requires Android 10+",
                detail = "Play-compliant Scoped MediaStore saving is supported on Android 10 and newer without broad storage permissions."
            )
        }

        val resolver = context.contentResolver
        val isVideo = candidate.mediaType == WhatsAppMediaType.VIDEO || candidate.mimeType.startsWith("video/")
        val collection = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val relativeDir = if (isVideo) {
            "${Environment.DIRECTORY_MOVIES}/Nexus WhatsApp"
        } else {
            "${Environment.DIRECTORY_PICTURES}/Nexus WhatsApp"
        }
        val safeName = sanitizeOutputFileName(candidate.displayName, isVideo)

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
            put(MediaStore.MediaColumns.MIME_TYPE, candidate.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val destUri = runCatching { resolver.insert(collection, values) }.getOrNull()
            ?: return@withContext GallerySaveOutcome(
                success = false,
                title = "Gallery save blocked",
                detail = "Android MediaStore declined creating a gallery entry."
            )

        var bytesCopied = 0L
        val writeResult = runCatching {
            resolver.openInputStream(sourceUri)?.use { input ->
                resolver.openOutputStream(destUri)?.use { output ->
                    bytesCopied = input.copyTo(output)
                    output.flush()
                } ?: error("OutputStream unavailable")
            } ?: error("InputStream unavailable")
        }

        if (writeResult.isFailure || bytesCopied <= 0L) {
            runCatching { resolver.delete(destUri, null, null) }
            return@withContext GallerySaveOutcome(
                success = false,
                title = "Download failed",
                detail = writeResult.exceptionOrNull()?.localizedMessage
                    ?: "No media bytes were written; file was not saved."
            )
        }

        val publishValues = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        runCatching { resolver.update(destUri, publishValues, null, null) }

        val verifiedSize = runCatching {
            resolver.query(destUri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getLong(0) else bytesCopied
            } ?: bytesCopied
        }.getOrDefault(bytesCopied)

        if (verifiedSize <= 0L) {
            return@withContext GallerySaveOutcome(
                success = false,
                title = "Save verification failed",
                detail = "Written gallery file reported zero size."
            )
        }

        GallerySaveOutcome(
            success = true,
            title = "Saved to Gallery",
            detail = "Verified \"$safeName\" saved in $relativeDir (${formatBytes(verifiedSize)}).",
            savedUri = destUri,
            savedCandidate = candidate.copy(
                uriString = destUri.toString(),
                displayName = safeName,
                sizeBytes = verifiedSize,
                sourceLabel = "Saved Gallery"
            )
        )
    }

    fun openMediaInGallery(candidate: WhatsAppMediaCandidate): ExecutionResult {
        val uri = runCatching { Uri.parse(candidate.uriString) }.getOrNull()
            ?: return ExecutionResult(false, "Cannot open media", "Invalid media reference.")
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, candidate.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(viewIntent) }.isSuccess) {
            ExecutionResult(
                success = true,
                title = "Opened in Gallery",
                detail = "Viewing \"${candidate.displayName}\"."
            )
        } else {
            ExecutionResult(
                success = false,
                title = "No gallery viewer found",
                detail = "No installed photo/video viewer could open ${candidate.mimeType}."
            )
        }
    }

    fun openSystemGalleryApp(): ExecutionResult {
        val galleryIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_APP_GALLERY)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(galleryIntent) }.isSuccess) {
            return ExecutionResult(
                success = true,
                title = "Gallery opened",
                detail = "Opened device Gallery app."
            )
        }
        val mediaViewIntent = Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(mediaViewIntent) }.isSuccess) {
            ExecutionResult(
                success = true,
                title = "Gallery opened",
                detail = "Opened Android Photos / Gallery view."
            )
        } else {
            ExecutionResult(
                success = false,
                title = "Gallery app unavailable",
                detail = "Use \"Pick Photo / Video\" to browse saved media cleanly."
            )
        }
    }

    fun shareMediaViaWhatsApp(
        candidate: WhatsAppMediaCandidate,
        targetContactName: String?,
        permittedPackages: Set<String>
    ): ExecutionResult {
        checkWhatsAppPermission(permittedPackages)?.let { return it }
        val waPkg = resolveWhatsAppPackage()!!
        val uri = runCatching { Uri.parse(candidate.uriString) }.getOrNull()
            ?: return ExecutionResult(false, "Cannot share media", "Invalid media URI.")

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = candidate.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            setPackage(waPkg)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(shareIntent) }.isSuccess) {
            val recipientNote = if (!targetContactName.isNullOrBlank()) {
                "Pick $targetContactName in WhatsApp and tap Send."
            } else {
                "Pick the WhatsApp contact/chat and tap Send."
            }
            ExecutionResult(
                success = true,
                title = "Opened WhatsApp share",
                detail = "Sharing \"${candidate.displayName}\". $recipientNote",
                deliveryCapability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD
            )
        } else {
            ExecutionResult(
                success = false,
                title = "WhatsApp share failed",
                detail = "WhatsApp declined the media share intent."
            )
        }
    }

    suspend fun loadThumbnail(uriString: String, maxSizePx: Int = 220): ImageBitmap? = withContext(Dispatchers.IO) {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return@withContext null
        val resolver = context.contentResolver

        // Try DocumentsContract / ContentResolver thumbnail first (handles both images & video frames safely)
        if (DocumentsContract.isDocumentUri(context, uri)) {
            val docThumb = runCatching {
                DocumentsContract.getDocumentThumbnail(resolver, uri, Point(maxSizePx, maxSizePx), null)
            }.getOrNull()
            if (docThumb != null) return@withContext docThumb.asImageBitmap()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val crThumb = runCatching {
                resolver.loadThumbnail(uri, Size(maxSizePx, maxSizePx), null)
            }.getOrNull()
            if (crThumb != null) return@withContext crThumb.asImageBitmap()
        }

        // Downsampled BitmapFactory fallback for image URIs
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (bounds.outWidth / sample > maxSizePx * 2 || bounds.outHeight / sample > maxSizePx * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }?.asImageBitmap()
        }.getOrNull()
    }

    private fun launchWhatsAppUpdatesOrMain(waPkg: String): Pair<Boolean, Boolean> {
        val statusIntent = Intent(Intent.ACTION_VIEW, Uri.parse("whatsapp://status")).apply {
            setPackage(waPkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (statusIntent.resolveActivity(context.packageManager) != null &&
            runCatching { context.startActivity(statusIntent) }.isSuccess
        ) {
            return true to false
        }
        val mainIntent = context.packageManager.getLaunchIntentForPackage(waPkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false to true
        return runCatching { context.startActivity(mainIntent) }.isSuccess to true
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun detectMediaType(mime: String, name: String): WhatsAppMediaType? {
        val lowerName = name.lowercase()
        return when {
            mime.startsWith("image/") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") ||
                lowerName.endsWith(".png") || lowerName.endsWith(".webp") -> WhatsAppMediaType.PHOTO
            mime.startsWith("video/") || lowerName.endsWith(".mp4") || lowerName.endsWith(".mkv") ||
                lowerName.endsWith(".3gp") || lowerName.endsWith(".webm") -> WhatsAppMediaType.VIDEO
            else -> null
        }
    }

    private fun normalizeMimeType(mime: String, type: WhatsAppMediaType, name: String): String {
        if (mime.contains("/") && mime != "application/octet-stream") return mime
        val lower = name.lowercase()
        return when (type) {
            WhatsAppMediaType.VIDEO -> when {
                lower.endsWith(".mkv") -> "video/x-matroska"
                lower.endsWith(".webm") -> "video/webm"
                else -> "video/mp4"
            }
            else -> when {
                lower.endsWith(".png") -> "image/png"
                lower.endsWith(".webp") -> "image/webp"
                else -> "image/jpeg"
            }
        }
    }

    private fun resolveEffectiveTimestamp(displayName: String, lastModified: Long): Long {
        if (lastModified > 0L) return lastModified
        val match = Regex("(?:IMG|VID)-(\\d{8})-WA").find(displayName)
        if (match != null) {
            val parsed = runCatching {
                SimpleDateFormat("yyyyMMdd", Locale.US).parse(match.groupValues[1])?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

    private fun matchesDateFilter(
        timestampMillis: Long,
        displayName: String,
        dateHint: String?,
        relativeDateDays: Int?
    ): Boolean {
        if (relativeDateDays == null && dateHint.isNullOrBlank()) return true
        val now = System.currentTimeMillis()
        if (relativeDateDays != null) {
            val calStart = Calendar.getInstance().apply {
                timeInMillis = now
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.DAY_OF_YEAR, -relativeDateDays)
            }
            val startMs = calStart.timeInMillis
            val endMs = if (relativeDateDays <= 2) {
                startMs + 24L * 60L * 60L * 1000L
            } else {
                now + 60_000L
            }
            return timestampMillis in startMs..endMs
        }
        // Fuzzy specific day-month string match (e.g., "12 december" -> matches filename date or formatted date)
        val hintLower = dateHint.orEmpty().lowercase()
        val formattedDayMonth = SimpleDateFormat("d MMMM", Locale.ENGLISH).format(timestampMillis).lowercase()
        val formattedShort = SimpleDateFormat("d MMM", Locale.ENGLISH).format(timestampMillis).lowercase()
        val numericDay = Regex("\\b(\\d{1,2})\\b").find(hintLower)?.groupValues?.get(1)?.padStart(2, '0')
        val filenameMatches = numericDay != null && Regex("(?:IMG|VID)-\\d{6}$numericDay-WA").containsMatchIn(displayName)
        return formattedDayMonth == hintLower || formattedShort == hintLower || filenameMatches
    }

    private fun sanitizeOutputFileName(original: String, isVideo: Boolean): String {
        val trimmed = original.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (trimmed.isNotBlank() && trimmed.contains(".")) return trimmed
        val ext = if (isVideo) "mp4" else "jpg"
        return "Nexus_WA_${System.currentTimeMillis()}.$ext"
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
