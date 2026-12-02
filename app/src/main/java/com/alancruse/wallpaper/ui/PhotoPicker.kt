package com.alancruse.wallpaper.ui

import android.Manifest
import android.app.Activity
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.alancruse.wallpaper.ui.components.AccentButton
import com.alancruse.wallpaper.ui.components.GlassSheet
import com.alancruse.wallpaper.ui.components.Haptic
import com.alancruse.wallpaper.ui.components.liquidGlass
import com.alancruse.wallpaper.ui.components.pressScale
import com.alancruse.wallpaper.ui.components.rememberHaptics
import com.alancruse.wallpaper.ui.theme.LocalWallpaperColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class PhotoAlbum(
    val id: Long?,
    val name: String,
    val count: Int,
)

private data class PhotoItem(
    val id: Long,
    val contentUri: Uri,
    val bucketId: Long,
    val bucketName: String,
)

private enum class PhotoAccess {
    FULL,
    LIMITED,
    DENIED,
}

private data class GalleryQueryResult(
    val photos: List<PhotoItem>,
    val albums: List<PhotoAlbum>,
)

@Composable
fun GlassPhotoPicker(
    visible: Boolean,
    onPick: (Uri) -> Unit,
    onSystemPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val c = LocalWallpaperColors.current
    val haptic = rememberHaptics()

    var permTick by remember { mutableIntStateOf(0) }
    var mediaVersion by remember { mutableIntStateOf(0) }
    var requestedOnce by rememberSaveable { mutableStateOf(false) }
    var permanentlyDenied by rememberSaveable { mutableStateOf(false) }
    var selectedBucketId by remember { mutableStateOf<Long?>(null) }
    var albumMenuOpen by remember { mutableStateOf(false) }

    val access = remember(permTick) { currentPhotoAccess(context) }
    val hasAccess = access != PhotoAccess.DENIED
    val thumbCache = remember { LruCache<Long, ImageBitmap>(120) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        permTick++
        val updatedAccess = currentPhotoAccess(context)
        if (updatedAccess != PhotoAccess.DENIED) {
            permanentlyDenied = false
            mediaVersion++
        } else {
            val activity = context.findActivity()
            val canShowRationale = activity != null && requiredPhotoPermissions().any { perm ->
                ActivityCompat.shouldShowRequestPermissionRationale(activity, perm)
            }
            permanentlyDenied = !canShowRationale
        }
    }

    val lifecycleOwner = context.findActivity() as? LifecycleOwner ?: context as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val previous = currentPhotoAccess(context)
                permTick++
                if (previous != PhotoAccess.DENIED) {
                    permanentlyDenied = false
                    mediaVersion++
                }
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(visible) {
        if (!visible) {
            albumMenuOpen = false
            return@LaunchedEffect
        }
        permTick++
        val current = currentPhotoAccess(context)
        if (current == PhotoAccess.DENIED) {
            if (!requestedOnce) {
                requestedOnce = true
                permLauncher.launch(requiredPhotoPermissions())
            }
        } else {
            permanentlyDenied = false
            mediaVersion++
        }
    }

    var gallery by remember { mutableStateOf<GalleryQueryResult?>(null) }
    var loadingGallery by remember { mutableStateOf(false) }

    LaunchedEffect(visible, hasAccess, mediaVersion) {
        if (!visible || !hasAccess) return@LaunchedEffect
        loadingGallery = gallery == null
        val loaded = withContext(Dispatchers.IO) { queryGalleryImages(context.contentResolver) }
        gallery = loaded
        loadingGallery = false
        if (selectedBucketId != null && loaded.albums.none { it.id == selectedBucketId }) {
            selectedBucketId = null
        }
    }

    val albums = gallery?.albums ?: listOf(PhotoAlbum(null, "All photos", 0))
    val selectedAlbum = albums.firstOrNull { it.id == selectedBucketId } ?: albums.first()
    val visiblePhotos = remember(gallery, selectedBucketId) {
        val all = gallery?.photos.orEmpty()
        if (selectedBucketId == null) all else all.filter { it.bucketId == selectedBucketId }
    }

    GlassSheet(visible = visible, onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.7f),
        ) {
            if (!hasAccess) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(RoundedCornerShape(24.dp), 24.dp)
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(34.dp),
                        )
                        Text(
                            text = "Allow photo access to see your gallery here",
                            color = c.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                        )
                        AccentButton(
                            onClick = {
                                if (permanentlyDenied) {
                                    openAppSettings(context)
                                } else {
                                    requestedOnce = true
                                    permLauncher.launch(requiredPhotoPermissions())
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            text = "Allow",
                        )
                        val systemSrc = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .pressScale(systemSrc, 0.96f)
                                .liquidGlass(CircleShape, 100.dp)
                                .clickable(systemSrc, null) {
                                    haptic(Haptic.Tick)
                                    onSystemPicker()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Use system picker",
                                color = c.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box {
                        val chipSrc = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .pressScale(chipSrc, 0.95f)
                                .liquidGlass(CircleShape, 100.dp)
                                .clickable(chipSrc, null) {
                                    haptic(Haptic.Tick)
                                    albumMenuOpen = true
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = selectedAlbum.name,
                                color = c.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 180.dp),
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Choose album",
                                tint = c.textMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = albumMenuOpen,
                            onDismissRequest = { albumMenuOpen = false },
                            containerColor = c.elevatedSurface,
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            albums.forEach { album ->
                                val isSelected = album.id == selectedBucketId
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = album.name,
                                                color = if (isSelected) c.accent else c.textPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = 160.dp),
                                            )
                                            Text(
                                                text = album.count.toString(),
                                                color = c.textMuted,
                                                fontSize = 12.sp,
                                            )
                                        }
                                    },
                                    trailingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = c.accent,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        haptic(Haptic.Tick)
                                        selectedBucketId = album.id
                                        albumMenuOpen = false
                                    },
                                )
                            }
                        }
                    }

                    Text(
                        text = "More…",
                        color = c.accent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                haptic(Haptic.Tick)
                                onSystemPicker()
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }

                if (access == PhotoAccess.LIMITED) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Showing selected photos",
                            color = c.textMuted,
                            fontSize = 12.sp,
                        )
                        val moreSrc = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .pressScale(moreSrc, 0.95f)
                                .liquidGlass(CircleShape, 100.dp)
                                .clickable(moreSrc, null) {
                                    haptic(Haptic.Tick)
                                    permLauncher.launch(requiredPhotoPermissions())
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddPhotoAlternate,
                                contentDescription = null,
                                tint = c.accent,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "Select more photos",
                                color = c.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                when {
                    loadingGallery -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                color = c.accent,
                                strokeWidth = 2.5.dp,
                            )
                        }
                    }

                    visiblePhotos.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "No photos in this album",
                                color = c.textMuted,
                                fontSize = 14.sp,
                            )
                        }
                    }

                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = PaddingValues(bottom = 8.dp),
                        ) {
                            items(visiblePhotos, key = { it.id }) { item ->
                                PhotoGridCell(
                                    item = item,
                                    thumbCache = thumbCache,
                                    onClick = {
                                        haptic(Haptic.Confirm)
                                        onPick(item.contentUri)
                                        onDismiss()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoGridCell(
    item: PhotoItem,
    thumbCache: LruCache<Long, ImageBitmap>,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val c = LocalWallpaperColors.current
    val cellShape = RoundedCornerShape(10.dp)
    val thumb by produceState<ImageBitmap?>(
        initialValue = thumbCache.get(item.id),
        key1 = item.id,
    ) {
        if (value != null) return@produceState
        val loaded = withContext(Dispatchers.IO) {
            loadThumbnailBitmap(context.contentResolver, item.id, item.contentUri)?.asImageBitmap()
        }
        if (loaded != null) {
            thumbCache.put(item.id, loaded)
            value = loaded
        }
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(cellShape)
            .background(c.textPrimary.copy(alpha = 0.06f))
            .clickable(onClick = onClick),
    ) {
        val bmp = thumb
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private fun requiredPhotoPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun currentPhotoAccess(context: Context): PhotoAccess {
    fun granted(perm: String) =
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> when {
            granted(Manifest.permission.READ_MEDIA_IMAGES) -> PhotoAccess.FULL
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> PhotoAccess.LIMITED
            else -> PhotoAccess.DENIED
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            if (granted(Manifest.permission.READ_MEDIA_IMAGES)) PhotoAccess.FULL else PhotoAccess.DENIED
        else ->
            if (granted(Manifest.permission.READ_EXTERNAL_STORAGE)) PhotoAccess.FULL else PhotoAccess.DENIED
    }
}

private fun queryGalleryImages(resolver: ContentResolver): GalleryQueryResult {
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.BUCKET_ID,
        MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
    )
    val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
    val photos = ArrayList<PhotoItem>()
    val bucketCounts = LinkedHashMap<Long, Pair<String, Int>>()

    try {
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
            val bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val bucketId = cursor.getLong(bucketIdCol)
                val bucketName = cursor.getString(bucketNameCol)?.takeIf { it.isNotBlank() } ?: "Other"
                val contentUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                photos.add(PhotoItem(id = id, contentUri = contentUri, bucketId = bucketId, bucketName = bucketName))
                val prev = bucketCounts[bucketId]
                bucketCounts[bucketId] = if (prev == null) bucketName to 1 else prev.first to (prev.second + 1)
            }
        }
    } catch (_: SecurityException) {
        return GalleryQueryResult(emptyList(), listOf(PhotoAlbum(null, "All photos", 0)))
    }

    val albums = buildList {
        add(PhotoAlbum(id = null, name = "All photos", count = photos.size))
        bucketCounts.entries
            .sortedByDescending { it.value.second }
            .forEach { (bucketId, info) ->
                add(PhotoAlbum(id = bucketId, name = info.first, count = info.second))
            }
    }
    return GalleryQueryResult(photos = photos, albums = albums)
}

@Suppress("DEPRECATION")
private fun loadThumbnailBitmap(
    resolver: ContentResolver,
    id: Long,
    uri: Uri,
): Bitmap? = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        resolver.loadThumbnail(uri, Size(256, 256), null)
    } else {
        MediaStore.Images.Thumbnails.getThumbnail(
            resolver,
            id,
            MediaStore.Images.Thumbnails.MINI_KIND,
            null,
        )
    }
} catch (_: Throwable) {
    null
}

private fun openAppSettings(context: Context) {
    try {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        )
        context.startActivity(intent)
    } catch (_: Exception) {
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
