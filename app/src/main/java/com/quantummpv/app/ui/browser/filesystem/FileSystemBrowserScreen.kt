/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.browser.filesystem

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionStatus
import com.quantummpv.app.R
import com.quantummpv.app.domain.browser.FileSystemItem
import com.quantummpv.app.preferences.AppearancePreferences
import com.quantummpv.app.preferences.BrowserPreferences
import com.quantummpv.app.preferences.GesturePreferences
import com.quantummpv.app.preferences.MediaLayoutMode
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.presentation.components.pullrefresh.PullRefreshBox
import com.quantummpv.app.ui.browser.cards.FolderCard
import com.quantummpv.app.ui.browser.cards.SwipeableVideoActions
import com.quantummpv.app.ui.browser.cards.VideoCard
import com.quantummpv.app.ui.browser.cards.VideoCardUiConfig
import com.quantummpv.app.ui.browser.components.BrowserBottomBar
import com.quantummpv.app.ui.browser.components.BrowserTopBar
import com.quantummpv.app.ui.browser.components.ExpressiveScrollBar
import com.quantummpv.app.ui.browser.components.fastScrollGlyph
import com.quantummpv.app.ui.browser.dialogs.AddToPlaylistDialog
import com.quantummpv.app.ui.browser.dialogs.DeleteConfirmationDialog
import com.quantummpv.app.ui.browser.dialogs.FileOperationProgressDialog
import com.quantummpv.app.ui.browser.dialogs.FileSystemSortDialog
import com.quantummpv.app.ui.browser.dialogs.FolderPickerDialog
import com.quantummpv.app.ui.browser.dialogs.RenameDialog
import com.quantummpv.app.ui.browser.dialogs.VideoCompressorOverlay
import com.quantummpv.app.ui.browser.fab.FabScrollHelper
import com.quantummpv.app.ui.browser.selection.rememberSelectionManager
import com.quantummpv.app.ui.browser.sheets.PlayLinkSheet
import com.quantummpv.app.ui.browser.states.EmptyState
import com.quantummpv.app.ui.browser.states.LoadingState
import com.quantummpv.app.ui.browser.states.PermissionDeniedState
import com.quantummpv.app.ui.components.InlineSearchBar
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.theme.AppMotion
import com.quantummpv.app.ui.utils.LocalBackStack
import com.quantummpv.app.ui.utils.calculateResponsiveGridSpans
import com.quantummpv.app.ui.utils.navigateTo
import com.quantummpv.app.ui.utils.popSafely
import com.quantummpv.app.utils.media.CopyPasteOps
import com.quantummpv.app.utils.media.MediaUtils
import com.quantummpv.app.utils.media.OpenDocumentTreeContract
import com.quantummpv.app.utils.permission.PermissionUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import java.io.File
import kotlin.coroutines.coroutineContext
import com.quantummpv.app.ui.utils.NavigationBackHandler as BackHandler

/**
 * Root File System Browser screen - shows storage volumes
 */
@Serializable
object FileSystemBrowserRootScreen : com.quantummpv.app.presentation.Screen {
  @OptIn(ExperimentalPermissionsApi::class)
  @Composable
  override fun Content() {
    FileSystemBrowserScreen(path = null)
  }
}

/**
 * File System Directory screen - shows contents of a specific directory
 */
@Serializable
data class FileSystemDirectoryScreen(
  val path: String,
) : com.quantummpv.app.presentation.Screen {
  @OptIn(ExperimentalPermissionsApi::class)
  @Composable
  override fun Content() {
    FileSystemBrowserScreen(path = path)
  }
}

/**
 * File System Browser screen - browses directories and shows both folders and videos
 * @param path The directory path to browse, or null for storage roots
 */
@OptIn(ExperimentalPermissionsApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FileSystemBrowserScreen(path: String? = null) {
  val context = LocalContext.current
  val backstack = LocalBackStack.current
  val coroutineScope = rememberCoroutineScope()
  val browserPreferences = koinInject<BrowserPreferences>()
  val folderSortType by browserPreferences.folderSortType.collectAsState()
  val folderSortOrder by browserPreferences.folderSortOrder.collectAsState()
  val appearancePreferences = koinInject<com.quantummpv.app.preferences.AppearancePreferences>()
  val showQuickPlayFab by appearancePreferences.showQuickPlayFab.collectAsState()
  val quickPlayFabDirect by appearancePreferences.quickPlayFabDirect.collectAsState()
  val playerPreferences = koinInject<com.quantummpv.app.preferences.PlayerPreferences>()
  val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

  // ViewModel - use path parameter if provided, otherwise show roots
  val viewModel: FileSystemBrowserViewModel =
    viewModel(
      key = "FileSystemBrowser_${path ?: "root"}",
      factory =
        FileSystemBrowserViewModel.factory(
          context.applicationContext as android.app.Application,
          path,
        ),
    )

  // State collection
  val currentPath by viewModel.currentPath.collectAsState()
  val items by viewModel.items.collectAsState()
  val videoFilesWithPlayback by viewModel.videoFilesWithPlayback.collectAsState()
  val newVideoIds by viewModel.newVideoIds.collectAsState()
  val watchedVideoIds by viewModel.watchedVideoIds.collectAsState()
  val isLoading by viewModel.isLoading.collectAsState()
  val error by viewModel.error.collectAsState()
  val isAtRoot by viewModel.isAtRoot.collectAsState()
  val breadcrumbs by viewModel.breadcrumbs.collectAsState()
  val playlistMode by playerPreferences.playlistMode.collectAsState()
  val itemsWereDeletedOrMoved by viewModel.itemsWereDeletedOrMoved.collectAsState()
  val showSubtitleIndicator by browserPreferences.showSubtitleIndicator.collectAsState()

  // Use standalone local states instead of CompositionLocal to avoid scroll issues with predictive back gesture
  val mediaLayoutMode by browserPreferences.mediaLayoutMode.collectAsState()
  val listState = remember { LazyListState() }
  val gridState = rememberLazyGridState()

  // UI state
  val isRefreshing = remember { mutableStateOf(false) }
  val showLinkDialog = remember { mutableStateOf(false) }
  val sortDialogOpen = rememberSaveable { mutableStateOf(false) }
  var deleteDialogOpen by rememberSaveable { mutableStateOf(false) }
  val renameDialogOpen = rememberSaveable { mutableStateOf(false) }
  var swipeRenameVideo by remember { mutableStateOf<com.quantummpv.app.domain.media.model.Video?>(null) }
  var swipeDeleteVideo by remember { mutableStateOf<com.quantummpv.app.domain.media.model.Video?>(null) }
  val addToPlaylistDialogOpen = rememberSaveable { mutableStateOf(false) }
  val compressorDialogOpen = rememberSaveable { mutableStateOf(false) }

  // FAB visibility for scroll-based hiding
  val isFabVisible = remember { mutableStateOf(true) }
  val isFabExpanded = remember { mutableStateOf(false) }

  // Search state
  var searchQuery by rememberSaveable { mutableStateOf("") }
  var isSearching by rememberSaveable { mutableStateOf(false) }
  val topBarSearchAction =
    com.quantummpv.app.ui.browser.mainTabSearchAction(isSearching) {
      isSearching = true
    }
  var searchResults by remember { mutableStateOf<List<FileSystemItem>>(emptyList()) }
  var isSearchLoading by remember { mutableStateOf(false) }
  val keyboardController = LocalSoftwareKeyboardController.current
  val focusRequester = remember { FocusRequester() }

  // Get navigation bar height from MainScreen
  val navigationBarHeight = com.quantummpv.app.ui.browser.LocalNavigationBarHeight.current

  // Copy/Move state
  val folderPickerOpen = rememberSaveable { mutableStateOf(false) }
  val operationType = remember { mutableStateOf<CopyPasteOps.OperationType?>(null) }
  var pendingTransfer by remember { mutableStateOf<Pair<CopyPasteOps.OperationType, String>?>(null) }
  val progressDialogOpen = rememberSaveable { mutableStateOf(false) }
  val operationProgress by CopyPasteOps.operationProgress.collectAsState()

  // Bottom bar visibility state
  var showFloatingBottomBar by remember { mutableStateOf(false) }
  var showBottomNavigation by remember { mutableStateOf(true) }

  // Animation duration for responsive slide animations
  val animationDuration = 200

  // Pictures open in the image viewer; they are never queued for the player.
  val videos = items.filterIsInstance<FileSystemItem.VideoFile>().map { it.video }.filterNot(com.quantummpv.app.domain.media.LocalImages::isImage)

  val selectionManager =
    rememberSelectionManager(
      items = items,
      getId = ::fileSystemSelectionId,
      onDeleteItems = { selectedItems, _ ->
        // A ZIP is deleted as the single file it is.
        val (archives, selectedFolders) =
          selectedItems.filterIsInstance<FileSystemItem.Folder>().partition { com.quantummpv.app.domain.archive.ZipMedia.isZip(File(it.path)) }
        val selectedVideos =
          selectedItems.filterIsInstance<FileSystemItem.VideoFile>().map { it.video } +
            archives.map { com.quantummpv.app.domain.media.plainFileVideo(File(it.path), "application/zip") }
        var deleted = 0
        var failed = 0

        if (selectedFolders.isNotEmpty()) {
          val (folderDeleted, folderFailed) = viewModel.deleteFolders(selectedFolders)
          deleted += folderDeleted
          failed += folderFailed
        }

        if (selectedVideos.isNotEmpty()) {
          val (videoDeleted, videoFailed) = viewModel.deleteVideos(selectedVideos)
          deleted += videoDeleted
          failed += videoFailed
        }

        deleted to failed
      },
      onRenameItem = { selectedItem, newName ->
        when (selectedItem) {
          is FileSystemItem.Folder ->
            if (viewModel.renameFolder(selectedItem, newName)) {
              Result.success(Unit)
            } else {
              Result.failure(IllegalStateException("Rename failed"))
            }

          is FileSystemItem.VideoFile -> viewModel.renameVideo(selectedItem.video, newName)
        }
      },
      onOperationComplete = { viewModel.refresh() },
    )

  val selectedItems = selectionManager.getSelectedItems()
  // A ZIP is listed as a folder but copied and moved as one file, never as a directory of its entries.
  val (selectedArchives, selectedFolders) =
    selectedItems.filterIsInstance<FileSystemItem.Folder>().partition { com.quantummpv.app.domain.archive.ZipMedia.isZip(File(it.path)) }
  val selectedVideos = selectedItems.filterIsInstance<FileSystemItem.VideoFile>().map { it.video }
  val selectedArchiveFiles = selectedArchives.map { com.quantummpv.app.domain.media.plainFileVideo(File(it.path), "application/zip") }
  val isInSelectionMode = selectionManager.isInSelectionMode
  val selectedCount = selectionManager.selectedCount
  val totalCount = items.size
  // Playlists hold playable media only, so a selection with a picture or a ZIP offers no Add to playlist.
  val onlyVideosSelected =
    selectedVideos.isNotEmpty() && selectedFolders.isEmpty() && selectedArchives.isEmpty() &&
      selectedVideos.none(com.quantummpv.app.domain.media.LocalImages::isImage)

  suspend fun selectedPlayableVideos(): List<com.quantummpv.app.domain.media.model.Video> {
    val videosFromFolders =
      (selectedFolders + selectedArchives).flatMap { folder ->
        collectVideosRecursively(context, folder.path)
      }
    return (selectedVideos + videosFromFolders).distinctBy { it.path }
  }

  // Update bottom bar visibility with optimized animation sequencing
  LaunchedEffect(isInSelectionMode) {
    if (isInSelectionMode) {
      // Entering selection mode: Hide bottom navigation immediately, then show floating bar
      showBottomNavigation = false
      showFloatingBottomBar = true
    } else {
      // Exiting selection mode: Hide floating bar and show bottom navigation immediately for better responsiveness
      showFloatingBottomBar = false
      showBottomNavigation = true
    }
  }

  // Permissions
  val permissionState =
    PermissionUtils.handleStoragePermission(
      onPermissionGranted = { viewModel.refresh() },
    )

  var isPermissionSetupCompleted by androidx.compose.runtime.saveable.rememberSaveable {
    androidx.compose.runtime.mutableStateOf(
      permissionState.status == com.google.accompanist.permissions.PermissionStatus.Granted ||
        browserPreferences.onboardingCompleted.get(),
    )
  }

  com.quantummpv.app.ui.browser.NavigationBarSelectionEffect(isInSelectionMode)
  val isActiveRoot = isAtRoot && com.quantummpv.app.ui.utils.LocalNavigationPageActive.current
  androidx.lifecycle.compose.LifecycleResumeEffect(isActiveRoot, showBottomNavigation, isPermissionSetupCompleted) {
    if (isActiveRoot) {
      try {
        val mainScreenObj = com.quantummpv.app.ui.browser.MainScreen

        // Update all MainScreen states in one call to reduce overhead
        mainScreenObj.updateBottomBarVisibility(showBottomNavigation)
        mainScreenObj.updatePermissionState(
          isDenied = !isPermissionSetupCompleted,
        )
      } catch (e: Exception) {
        Log.e("FileSystemBrowserScreen", "Failed to update MainScreen state", e)
      }
    }
    onPauseOrDispose { }
  }

  // File picker
  val filePicker =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
      uri?.let {
        runCatching {
          context.contentResolver.takePersistableUriPermission(
            it,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
          )
        }
        MediaUtils.playFile(it.toString(), context, "open_file")
      }
    }

  // Tree picker for Play Store-safe copy/move destinations
  val folderNotCreated = stringResource(R.string.file_op_folder_not_created)
  val treePickerLauncher =
    rememberLauncherForActivityResult(
      contract = OpenDocumentTreeContract(),
    ) { uri ->
      if (uri == null || operationType.value == null) return@rememberLauncherForActivityResult

      runCatching {
        context.contentResolver.takePersistableUriPermission(
          uri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
      }

      progressDialogOpen.value = true
      val op = operationType.value
      CopyPasteOps.beginTransfer()
      coroutineScope.launch {
        // Same contents as a direct copy: loose files and ZIPs as files, folders rebuilt below the picked folder.
        suspend fun transfer(
          files: List<com.quantummpv.app.domain.media.model.Video>,
          target: android.net.Uri?,
        ) = CopyPasteOps.runBatch {
          when {
            target == null -> Result.failure(java.io.IOException(folderNotCreated))
            op is CopyPasteOps.OperationType.Copy -> CopyPasteOps.copyFilesToTreeUri(context, files, target)
            op is CopyPasteOps.OperationType.Move -> CopyPasteOps.moveFilesToTreeUri(context, files, target)
            else -> Result.success(Unit)
          }
        }
        val loose = selectedVideos + selectedArchiveFiles
        if (loose.isNotEmpty() && !transfer(loose, uri)) return@launch
        for (folder in selectedFolders) {
          val contents = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { transferContents(File(folder.path)) }
          for ((relative, files) in contents) {
            val target =
              kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                CopyPasteOps.treeSubfolder(context, uri, transferFolderNames(folder.name, relative))
              }
            if (!transfer(files, target)) return@launch
          }
        }
        CopyPasteOps.finishTransfer()
      }
    }

  // Listen for lifecycle resume events
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
          viewModel.refresh()
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  // Search functionality - recursive search through all subfolders
  LaunchedEffect(isSearching) {
    if (isSearching) {
      focusRequester.requestFocus()
      keyboardController?.show()
    }
  }

  LaunchedEffect(searchQuery, isSearching, isAtRoot, items) {
    if (isSearching && searchQuery.isNotBlank()) {
      delay(250)
      isSearchLoading = true
      try {
        val results =
          if (isAtRoot) {
            items
              .filterIsInstance<FileSystemItem.Folder>()
              .flatMap { storageVolume ->
                runCatching {
                  Log.d("FileSystemBrowserScreen", "Searching in storage volume: ${storageVolume.path}")
                  com.quantummpv.app.ui.browser.filesystem.searchRecursively(
                    context,
                    storageVolume.path,
                    searchQuery,
                  )
                }.getOrElse { error ->
                  Log.e("FileSystemBrowserScreen", "Error searching volume ${storageVolume.path}", error)
                  emptyList()
                }
              }.distinctBy { item ->
                when (item) {
                  is FileSystemItem.VideoFile -> item.video.path
                  is FileSystemItem.Folder -> item.path
                }
              }
          } else {
            Log.d("FileSystemBrowserScreen", "Searching in directory: $currentPath")
            com.quantummpv.app.ui.browser.filesystem
              .searchRecursively(context, currentPath, searchQuery)
          }

        searchResults = results
      } catch (e: Exception) {
        Log.e("FileSystemBrowserScreen", "Error during search", e)
        searchResults = emptyList()
      } finally {
        isSearchLoading = false
      }
    } else {
      searchResults = emptyList()
    }
  }

  // Optimized predictive back handler for immediate response
  val shouldHandleBack = isInSelectionMode || isSearching || isFabExpanded.value
  BackHandler(enabled = shouldHandleBack) {
    when {
      isFabExpanded.value -> isFabExpanded.value = false
      isInSelectionMode -> selectionManager.clear()
      isSearching -> {
        isSearching = false
        searchQuery = ""
      }
    }
  }

  // Track scroll for FAB visibility
  com.quantummpv.app.ui.browser.fab.FabScrollHelper.trackScrollForFabVisibility(
    listState = listState,
    gridState = if (mediaLayoutMode == com.quantummpv.app.preferences.MediaLayoutMode.GRID) gridState else null,
    isFabVisible = isFabVisible,
    expanded = isFabExpanded.value,
    onExpandedChange = { isFabExpanded.value = it },
  )

  // Main content
  Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
      topBar = {
        com.quantummpv.app.ui.browser.DockSearchTopBarSwitcher(
          searchActive = isSearching,
          searchBar = {
            // Search mode - show search bar instead of top bar
            InlineSearchBar(
              query = searchQuery,
              onQueryChange = { searchQuery = it },
              onSearch = { },
              modifier =
                Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 16.dp),
              inputFieldModifier = Modifier.focusRequester(focusRequester),
              placeholder = {
                Text(
                  if (isAtRoot) {
                    "Search in all storage volumes..."
                  } else {
                    "Search in ${breadcrumbs.lastOrNull()?.name ?: "folder"}..."
                  },
                )
              },
              leadingIcon = {
                Icon(
                  imageVector = Icons.RoundedFilled.Search,
                  contentDescription =
                    androidx.compose.ui.res.stringResource(
                      com.quantummpv.app.R.string.settings_search_title,
                    ),
                )
              },
              trailingIcon = {
                IconButton(
                  onClick = {
                    isSearching = false
                    searchQuery = ""
                  },
                ) {
                  Icon(
                    imageVector = Icons.RoundedFilled.Close,
                    contentDescription =
                      androidx.compose.ui.res.stringResource(
                        com.quantummpv.app.R.string.generic_cancel,
                      ),
                  )
                }
              },
              shape = RoundedCornerShape(28.dp),
              tonalElevation = 6.dp,
            )
          },
          topBar = {
            BrowserTopBar(
              title =
                if (isAtRoot) {
                  stringResource(com.quantummpv.app.R.string.app_name)
                } else {
                  breadcrumbs.lastOrNull()?.name ?: "Tree View"
                },
              isInSelectionMode = isInSelectionMode,
              selectedCount = selectedCount,
              totalCount = totalCount,
              onBackClick =
                if (isAtRoot) {
                  null
                } else {
                  { backstack.popSafely() }
                },
              onCancelSelection = { selectionManager.clear() },
              additionalActions = {
                if (!isInSelectionMode) com.quantummpv.app.ui.browser.components.FolderQuickSortButton(
                  sortType = folderSortType,
                  sortOrder = folderSortOrder,
                  onSortChange = { type, order ->
                    browserPreferences.folderSortType.set(type)
                    browserPreferences.folderSortOrder.set(order)
                  },
                  onMoreOptions = { sortDialogOpen.value = true },
                )
              },
              onSearchClick = topBarSearchAction,
              onSettingsClick = {
                backstack.navigateTo(com.quantummpv.app.ui.preferences.PreferencesScreen)
              },
              isSingleSelection = selectionManager.isSingleSelection,
              onInfoClick =
                if (selectedVideos.size == 1 && selectedFolders.isEmpty()) {
                  {
                    val video = selectedVideos.firstOrNull()
                    if (video != null) {
                      val intent = Intent(context, com.quantummpv.app.ui.mediainfo.MediaInfoActivity::class.java)
                      intent.action = Intent.ACTION_VIEW
                      intent.data = video.uri
                      context.startActivity(intent)
                      selectionManager.clear()
                    }
                  }
                } else {
                  null
                },
              onShareClick = {
                coroutineScope.launch {
                  val videosToShare = selectedPlayableVideos()
                  if (videosToShare.isNotEmpty()) {
                    MediaUtils.shareVideos(context, videosToShare)
                  }
                }
              },
              onPlayClick = {
                coroutineScope.launch {
                  // Pictures never reach the queue; copy and share keep them.
                  val videosToPlay = selectedPlayableVideos().filterNot(com.quantummpv.app.domain.media.LocalImages::isImage)
                  if (videosToPlay.isNotEmpty()) {
                    playVideosAsPlaylist(context, videosToPlay)
                  }
                  selectionManager.clear()
                }
              },
              onDeleteClick = { deleteDialogOpen = true },
              onSelectAll = { selectionManager.selectAll() },
              onInvertSelection = { selectionManager.invertSelection() },
              onDeselectAll = { selectionManager.clear() },
              onAddToPlaylistClick =
                if (onlyVideosSelected) {
                  { addToPlaylistDialogOpen.value = true }
                } else {
                  null
                },
            )
          },
        )
      },
      floatingActionButton = {
        val navigationBarHeight = com.quantummpv.app.ui.browser.LocalNavigationBarHeight.current
        val miniPlayerClearance = com.quantummpv.app.ui.browser.NavigationBarState.miniPlayerClearance
        if (isAtRoot) {
          val isFabShouldBeVisible =
            showQuickPlayFab &&
              !isInSelectionMode &&
              isFabVisible.value &&
              !com.quantummpv.app.ui.browser.MainScreen
                .getPermissionDeniedState()

          FloatingActionButtonMenu(
            modifier =
              Modifier.padding(
                bottom = (navigationBarHeight - 16.dp).coerceAtLeast(0.dp) + miniPlayerClearance,
              ),
            expanded = isFabExpanded.value && !quickPlayFabDirect,
            button = {
              TooltipBox(
                positionProvider =
                  TooltipDefaults.rememberTooltipPositionProvider(
                    if (isFabExpanded.value && !quickPlayFabDirect) {
                      TooltipAnchorPosition.Start
                    } else {
                      TooltipAnchorPosition.Above
                    },
                  ),
                tooltip = {
                  PlainTooltip {
                    Text(
                      androidx.compose.ui.res
                        .stringResource(com.quantummpv.app.R.string.ui_toggle_menu),
                    )
                  }
                },
                state = rememberTooltipState(),
              ) {
                ToggleFloatingActionButton(
                  modifier =
                    Modifier
                      .animateFloatingActionButton(
                        visible = isFabShouldBeVisible,
                        alignment = Alignment.BottomEnd,
                      ),
                  checked = isFabExpanded.value && !quickPlayFabDirect,
                  onCheckedChange = {
                    if (quickPlayFabDirect) {
                      coroutineScope.launch {
                        val lastPlayed =
                          com.quantummpv.app.utils.history.RecentlyPlayedOps
                            .getLastPlayedEntity()
                        if (lastPlayed != null) {
                          MediaUtils.playFile(
                            source = lastPlayed.filePath,
                            context = context,
                            launchSource = "quick_play_fab",
                            title =
                              lastPlayed.videoTitle?.takeIf { it.isNotBlank() }
                                ?: lastPlayed.fileName.takeIf { it.isNotBlank() },
                          )
                        }
                      }
                    } else {
                      isFabExpanded.value = !isFabExpanded.value
                    }
                  },
                ) {
                  val imageVector by remember {
                    derivedStateOf {
                      if (checkedProgress > 0.5f && !quickPlayFabDirect) Icons.RoundedFilled.Close else Icons.RoundedFilled.PlayArrow
                    }
                  }
                  Icon(
                    imageVector = imageVector,
                    contentDescription = null,
                    modifier = Modifier.animateIcon({ if (quickPlayFabDirect) 0f else checkedProgress }),
                  )
                }
              }
            },
          ) {
            if (!quickPlayFabDirect) {
              FloatingActionButtonMenuItem(
                onClick = {
                  isFabExpanded.value = false
                  filePicker.launch(arrayOf("video/*"))
                },
                icon = { Icon(Icons.RoundedFilled.FileOpen, contentDescription = null) },
                text = {
                  Text(
                    text =
                      androidx.compose.ui.res
                        .stringResource(com.quantummpv.app.R.string.ui_open_file),
                  )
                },
              )

              FloatingActionButtonMenuItem(
                onClick = {
                  isFabExpanded.value = false
                  coroutineScope.launch {
                    val recentlyPlayedVideos =
                      com.quantummpv.app.utils.history.RecentlyPlayedOps.getRecentlyPlayed(
                        limit = 1,
                      )
                    val lastPlayed = recentlyPlayedVideos.firstOrNull()
                    if (lastPlayed != null) {
                      MediaUtils.playFile(lastPlayed.filePath, context, "recently_played_button")
                    }
                  }
                },
                icon = { Icon(Icons.RoundedFilled.History, contentDescription = null) },
                text = {
                  Text(
                    text =
                      androidx.compose.ui.res.stringResource(
                        com.quantummpv.app.R.string.pref_advanced_enable_recently_played_title,
                      ),
                  )
                },
              )

              FloatingActionButtonMenuItem(
                onClick = {
                  isFabExpanded.value = false
                  showLinkDialog.value = true
                },
                icon = { Icon(Icons.RoundedFilled.Link, contentDescription = null) },
                text = {
                  Text(
                    text =
                      androidx.compose.ui.res
                        .stringResource(com.quantummpv.app.R.string.ui_open_link),
                  )
                },
              )
            }
          }
        }
      }
  ) { padding ->
      Box(modifier = Modifier.padding(padding)) {
        if (isPermissionSetupCompleted && permissionState.status == PermissionStatus.Granted) {
            if (isSearching) {
              // Show search results
              FileSystemSearchContent(
                listState = listState, // Use the main listState for FAB tracking
                gridState = gridState,
                searchQuery = searchQuery,
                searchResults = searchResults,
                isLoading = isSearchLoading,
                videoFilesWithPlayback = videoFilesWithPlayback,
                newVideoIds = newVideoIds,
                watchedVideoIds = watchedVideoIds,
                showSubtitleIndicator = showSubtitleIndicator,
                isAtRoot = isAtRoot,
                navigationBarHeight = navigationBarHeight,
                isFabVisible = isFabVisible, // Pass FAB visibility state
                onVideoClick = { video ->
                  if (com.quantummpv.app.domain.media.LocalImages.isImage(video)) {
                    backstack.navigateTo(com.quantummpv.app.ui.imageviewer.ImageViewerScreen(listOf(video.path), 0))
                  } else {
                    MediaUtils.playFile(video, context, "search")
                  }
                },
                onFolderClick = { folder ->
                  backstack.navigateTo(FileSystemDirectoryScreen(folder.path))
                  isSearching = false
                  searchQuery = ""
                },
                modifier = Modifier,
              )
            } else {
              FileSystemBrowserContent(
                listState = listState,
                gridState = gridState,
                items = items,
                videoFilesWithPlayback = videoFilesWithPlayback,
                newVideoIds = newVideoIds,
                watchedVideoIds = watchedVideoIds,
                isLoading = isLoading && items.isEmpty(),
                isRefreshing = isRefreshing,
                error = error,
                isAtRoot = isAtRoot,
                breadcrumbs = breadcrumbs,
                playlistMode = playlistMode,
                itemsWereDeletedOrMoved = itemsWereDeletedOrMoved,
                showSubtitleIndicator = showSubtitleIndicator,
                navigationBarHeight = navigationBarHeight,
                onRefresh = { viewModel.refreshAndAwait() },
                onFolderClick = { folder ->
                  if (isInSelectionMode) {
                    selectionManager.toggle(folder)
                  } else {
                    backstack.navigateTo(FileSystemDirectoryScreen(folder.path))
                  }
                },
                onFolderLongClick = { folder ->
                  selectionManager.handleLongClick(folder)
                },
                onVideoClick = { videoFile ->
                  val video = videoFile.video
                  if (isInSelectionMode) {
                    selectionManager.toggle(videoFile)
                  } else if (com.quantummpv.app.domain.media.LocalImages.isImage(video)) {
                    val images =
                      items
                        .filterIsInstance<FileSystemItem.VideoFile>()
                        .map { it.video }
                        .filter(com.quantummpv.app.domain.media.LocalImages::isImage)
                        .map { it.path }
                    backstack.navigateTo(com.quantummpv.app.ui.imageviewer.ImageViewerScreen(images, images.indexOf(video.path)))
                  } else {
                    // If playlist mode is enabled, play all videos in current folder starting from clicked one
                    if (playlistMode) {
                      val allVideos = videos
                      val startIndex = allVideos.indexOfFirst { it.id == video.id }
                      if (startIndex >= 0) {
                        if (allVideos.size == 1) {
                          // Single video - play normally
                          MediaUtils.playFile(video, context)
                        } else {
                          MediaUtils.playFiles(allVideos, context, startIndex)
                        }
                      } else {
                        MediaUtils.playFile(video, context)
                      }
                    } else {
                      MediaUtils.playFile(video, context)
                    }
                  }
                },
                onVideoLongClick = { videoFile ->
                  selectionManager.handleLongClick(videoFile)
                },
                onWatchedChange = { videoFile, watched -> viewModel.setWatched(videoFile.video, watched) },
                onRename = { video -> swipeRenameVideo = video },
                onDelete = { video -> swipeDeleteVideo = video },
                onBreadcrumbClick = { component ->
                  // Navigate to the breadcrumb by popping until we reach it
                  // or pushing if it's a new path
                  backstack.navigateTo(FileSystemDirectoryScreen(component.fullPath))
                },
                selectionManager = selectionManager,
                modifier = Modifier,
                isInSelectionMode = isInSelectionMode,
              )
            }
        } else if (isPermissionSetupCompleted) {
          com.quantummpv.app.ui.browser.states.StoragePermissionPrompt(
            onRequestPermission = { permissionState.launchPermissionRequest() },
          )
        } else {
          PermissionDeniedState(
            onRequestPermission = { permissionState.launchPermissionRequest() },
            onNext = {
              isPermissionSetupCompleted = true
              viewModel.refresh()
            },
            modifier = Modifier,
          )
        }

        FabScrollHelper.FabScrim(
          visible = isFabExpanded.value && !quickPlayFabDirect,
          onDismiss = { isFabExpanded.value = false },
        )
      }
    }

    // Independent Floating Bottom Bar - positioned at absolute bottom
    // Play Store gating is intentionally bypassed here.
    AnimatedVisibility(
      visible = showFloatingBottomBar,
      enter =
        slideInVertically(
          animationSpec =
            spring(
              dampingRatio = AppMotion.Spatial.Expressive.dampingRatio,
              stiffness = AppMotion.Spatial.Expressive.stiffness,
            ),
          initialOffsetY = { fullHeight -> fullHeight },
        ),
      exit =
        slideOutVertically(
          animationSpec =
            spring(
              dampingRatio = AppMotion.Spatial.Standard.dampingRatio,
              stiffness = AppMotion.Spatial.Standard.stiffness,
            ),
          targetOffsetY = { fullHeight -> fullHeight },
        ),
      modifier = Modifier.align(Alignment.BottomCenter),
    ) {
      BrowserBottomBar(
        isSelectionMode = selectionManager.isInSelectionMode,
        onCopyClick = {
          operationType.value = CopyPasteOps.OperationType.Copy
          if (CopyPasteOps.canUseDirectFileOperations()) {
            folderPickerOpen.value = true
          } else {
            treePickerLauncher.launch(null)
          }
        },
        onMoveClick = {
          operationType.value = CopyPasteOps.OperationType.Move
          if (CopyPasteOps.canUseDirectFileOperations()) {
            folderPickerOpen.value = true
          } else {
            treePickerLauncher.launch(null)
          }
        },
        onDownscaleClick = { compressorDialogOpen.value = true },
        onRenameClick = { renameDialogOpen.value = true },
        onDeleteClick = { deleteDialogOpen = true },
        onAddToPlaylistClick = { addToPlaylistDialogOpen.value = true },
        showDownscale =
          selectedVideos.isNotEmpty() && selectedVideos.none { it.isAudio || com.quantummpv.app.domain.media.LocalImages.isImage(it) } &&
            selectedFolders.isEmpty() && selectedArchives.isEmpty(),
        showRename = selectionManager.isSingleSelection,
        showAddToPlaylist = onlyVideosSelected,
        modifier = Modifier.padding(bottom = 0.dp),
      )
    }

    // Dialogs
    PlayLinkSheet(
      isOpen = showLinkDialog.value,
      onDismiss = { showLinkDialog.value = false },
      onPlayLink = { url -> MediaUtils.playFile(url, context, "play_link") },
    )

    FileSystemSortDialog(
      isOpen = sortDialogOpen.value,
      onDismiss = { sortDialogOpen.value = false },
      isAtRoot = isAtRoot,
    )

    if (deleteDialogOpen) {
      DeleteConfirmationDialog(
        isOpen = true,
        onDismiss = { deleteDialogOpen = false },
        onConfirm = {
          deleteDialogOpen = false
          selectionManager.deleteSelected()
        },
        itemType =
          when {
            (selectedFolders.isNotEmpty() || selectedArchives.isNotEmpty()) && selectedVideos.isNotEmpty() -> "item"
            selectedArchives.isNotEmpty() && selectedFolders.isEmpty() -> "file"
            selectedFolders.isNotEmpty() -> "folder"
            else -> "video"
          },
        itemCount = selectedCount,
        itemNames = selectedItems.map { it.name },
      )
    }

    swipeDeleteVideo?.let { video ->
      DeleteConfirmationDialog(
        isOpen = true,
        onDismiss = { swipeDeleteVideo = null },
        onConfirm = {
          swipeDeleteVideo = null
          coroutineScope.launch {
            viewModel.deleteVideos(listOf(video))
            viewModel.refresh()
          }
        },
        itemType = "video",
        itemCount = 1,
        itemNames = listOf(video.displayName),
      )
    }

    // Rename Dialog
    if (renameDialogOpen.value) {
      val selectedItem = selectedItems.firstOrNull()
      when (selectedItem) {
        is FileSystemItem.Folder -> {
          RenameDialog(
            isOpen = true,
            onDismiss = { renameDialogOpen.value = false },
            onConfirm = { newName ->
              renameDialogOpen.value = false
              selectionManager.renameSelected(newName)
            },
            currentName = selectedItem.name,
            itemType = "folder",
          )
        }

        is FileSystemItem.VideoFile -> {
          val video = selectedItem.video
          val baseName = video.displayName.substringBeforeLast('.')
          val extension = "." + video.displayName.substringAfterLast('.', "")
          RenameDialog(
            isOpen = true,
            onDismiss = { renameDialogOpen.value = false },
            onConfirm = { newName ->
              renameDialogOpen.value = false
              selectionManager.renameSelected(newName)
            },
            currentName = baseName,
            itemType = "file",
            extension = if (extension != ".") extension else null,
          )
        }

        null -> Unit
      }
    }

    swipeRenameVideo?.let { video ->
      val extension =
        video.displayName.substringAfterLast('.', "")
          .takeIf { it.isNotBlank() }
          ?.let { ".$it" }
      RenameDialog(
        isOpen = true,
        onDismiss = { swipeRenameVideo = null },
        onConfirm = { newName ->
          swipeRenameVideo = null
          coroutineScope.launch {
            viewModel.renameVideo(video, newName)
            viewModel.refresh()
          }
        },
        currentName = video.displayName.substringBeforeLast('.'),
        itemType = "video",
        extension = extension,
      )
    }

    // Video Compressor Overlay (for file system browser)
    if (compressorDialogOpen.value) {
      if (selectedVideos.isNotEmpty() && selectedVideos.none { it.isAudio }) {
        VideoCompressorOverlay(
          isOpen = true,
          videos = selectedVideos,
          onDismiss = {
            compressorDialogOpen.value = false
            selectionManager.clear()
            viewModel.refresh()
          },
        )
      } else {
        LaunchedEffect(Unit) {
          compressorDialogOpen.value = false
        }
      }
    }

    // Folder Picker Dialog
    FolderPickerDialog(
      isOpen = folderPickerOpen.value,
      currentPath = currentPath,
      onDismiss = { folderPickerOpen.value = false },
      onFolderSelected = { destinationPath ->
        folderPickerOpen.value = false
        val op = operationType.value
        if (op != null && selectedFolders.any { isTransferIntoItself(File(destinationPath), File(it.path)) }) {
          android.widget.Toast.makeText(context, R.string.file_op_into_itself, android.widget.Toast.LENGTH_SHORT).show()
        } else if (op != null) {
          pendingTransfer = op to destinationPath
        }
      },
    )

    val confirmation = pendingTransfer
    TransferConfirmationDialog(
      summary = confirmation?.let { (op, destinationPath) ->
        TransferConfirmationPolicy.summarize(
          videos = selectedVideos,
          archiveVideos = selectedArchiveFiles,
          folders = selectedFolders,
          destinationPath = destinationPath,
          isMove = op is CopyPasteOps.OperationType.Move,
        )
      },
      onDismiss = { pendingTransfer = null },
      onConfirm = {
        val (op, destinationPath) = confirmation ?: return@TransferConfirmationDialog
        pendingTransfer = null
        // Before launch: a Cancel tapped before the coroutine runs must still count.
        CopyPasteOps.beginTransfer()
        coroutineScope.launch {
          when (op) {
              is CopyPasteOps.OperationType.Move -> {
                val needFallback = mutableListOf<FileSystemItem.Folder>()
                for (folder in selectedFolders) {
                  val dst = File(destinationPath, folder.name)
                  if (!File(folder.path).renameTo(dst)) needFallback.add(folder)
                }

                if (selectedVideos.isNotEmpty() || selectedArchiveFiles.isNotEmpty()) {
                  progressDialogOpen.value = true
                  if (!CopyPasteOps.runBatch { CopyPasteOps.moveFiles(context, selectedVideos + selectedArchiveFiles, destinationPath) }) {
                    return@launch
                  }
                }

                if (needFallback.isNotEmpty()) {
                  progressDialogOpen.value = true
                  for (folder in needFallback) {
                    val contents = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { transferContents(File(folder.path)) }
                    for ((relative, files) in contents) {
                      val subDest = File(File(destinationPath, folder.name), relative).also { it.mkdirs() }.absolutePath
                      if (!CopyPasteOps.runBatch { CopyPasteOps.moveFiles(context, files, subDest) }) return@launch
                    }
                  }
                }

                if (selectedVideos.isEmpty() && selectedArchiveFiles.isEmpty() && needFallback.isEmpty()) {
                  viewModel.setItemsWereDeletedOrMoved()
                  selectionManager.clear()
                  viewModel.refresh()
                }
              }

              is CopyPasteOps.OperationType.Copy -> {
                if (selectedVideos.isNotEmpty() || selectedArchiveFiles.isNotEmpty()) {
                  progressDialogOpen.value = true
                  if (!CopyPasteOps.runBatch { CopyPasteOps.copyFiles(context, selectedVideos + selectedArchiveFiles, destinationPath) }) {
                    return@launch
                  }
                }

                if (selectedFolders.isNotEmpty()) {
                  progressDialogOpen.value = true
                  for (folder in selectedFolders) {
                    val contents = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { transferContents(File(folder.path)) }
                    for ((relative, files) in contents) {
                      val subDest = File(File(destinationPath, folder.name), relative).also { it.mkdirs() }.absolutePath
                      if (!CopyPasteOps.runBatch { CopyPasteOps.copyFiles(context, files, subDest) }) return@launch
                    }
                  }
                }
              }
            }
          CopyPasteOps.finishTransfer()
        }
      },
    )

    // File Operation Progress Dialog
    if (operationType.value != null) {
      FileOperationProgressDialog(
        isOpen = progressDialogOpen.value,
        operationType = operationType.value!!,
        progress = operationProgress,
        onCancel = {
          CopyPasteOps.cancelOperation()
        },
        onDismiss = {
          progressDialogOpen.value = false
          // Set flag if move operation was successful
          if (operationType.value is CopyPasteOps.OperationType.Move &&
            operationProgress.isComplete &&
            operationProgress.error == null
          ) {
            viewModel.setItemsWereDeletedOrMoved()
          }
          operationType.value = null
          selectionManager.clear()
          viewModel.refresh()
        },
      )
    }

    // Add to Playlist Dialog
    AddToPlaylistDialog(
      isOpen = addToPlaylistDialogOpen.value,
      videos = selectedVideos,
      onDismiss = { addToPlaylistDialogOpen.value = false },
      onSuccess = {
        selectionManager.clear()
        viewModel.refresh()
      },
    )
  }
}

/**
 * Recursively searches for files matching the query in a directory and its subdirectories
 */
suspend fun searchRecursively(
  context: Context,
  directoryPath: String,
  query: String,
): List<FileSystemItem> {
  coroutineContext.ensureActive()
  val results = mutableListOf<FileSystemItem>()

  try {
    Log.d("FileSystemBrowserScreen", "Scanning directory: $directoryPath for query: $query")
    // Scan the current directory
    val items =
      com.quantummpv.app.repository.MediaFileRepository
        .scanDirectory(context, directoryPath, showAllFileTypes = false)
        .getOrNull() ?: emptyList()

    Log.d("FileSystemBrowserScreen", "Found ${items.size} items in $directoryPath")

    // Filter items that match the search query (case-insensitive)
    items.forEach { item ->
      coroutineContext.ensureActive()
      when (item) {
        is FileSystemItem.VideoFile -> {
          if (item.video.displayName.contains(query, ignoreCase = true)) {
            Log.d("FileSystemBrowserScreen", "Found matching video: ${item.video.displayName}")
            results.add(item)
          }
        }
        is FileSystemItem.Folder -> {
          if (item.name.contains(query, ignoreCase = true)) {
            Log.d("FileSystemBrowserScreen", "Found matching folder: ${item.name}")
            results.add(item)
          }
          val subResults = searchRecursively(context, item.path, query)
          results.addAll(subResults)
        }
      }
    }

    Log.d("FileSystemBrowserScreen", "Returning ${results.size} results from $directoryPath")
  } catch (e: Exception) {
    Log.e("FileSystemBrowserScreen", "Error searching directory $directoryPath", e)
  }

  return results
}

private fun fileSystemSelectionId(item: FileSystemItem): String =
  when (item) {
    is FileSystemItem.Folder -> "folder:${item.path}"
    is FileSystemItem.VideoFile -> "video:${item.path}"
  }

/** Recursively collects the playable media of a folder and its subfolders; pictures are dropped and ZIPs are opened. */
private suspend fun collectVideosRecursively(
  context: Context,
  folderPath: String,
): List<com.quantummpv.app.domain.media.model.Video> {
  val videos = mutableListOf<com.quantummpv.app.domain.media.model.Video>()

  try {
    // Scan the current directory using MediaFileRepository
    val items =
      com.quantummpv.app.repository.MediaFileRepository
        .scanDirectory(context, folderPath, showAllFileTypes = false)
        .getOrNull() ?: emptyList()

    items.filterIsInstance<FileSystemItem.VideoFile>().forEach { videoFile ->
      if (!com.quantummpv.app.domain.media.LocalImages.isImage(videoFile.video)) videos.add(videoFile.video)
    }

    items.filterIsInstance<FileSystemItem.Folder>().forEach { folder ->
      videos.addAll(collectVideosRecursively(context, folder.path))
    }
  } catch (e: Exception) {
    Log.e("FileSystemBrowserScreen", "Error collecting videos from $folderPath", e)
  }

  return videos
}

/**
 * The media, pictures and ZIPs under [root], grouped by their folder relative to it, for folder copy and move. Unlike
 * playback this ignores what the browser shows (a hidden-pictures setting must not drop pictures from a copy), keeps
 * nested folders, and carries a ZIP as one file. Hidden files and folders are skipped, as before.
 *
 * Like folder deletion it never follows a symbolic link: a linked root gives nothing, a linked folder is not entered and
 * a linked file is not carried, and anything whose real path is outside [root] is dropped.
 */
internal fun transferContents(root: File): Map<String, List<com.quantummpv.app.domain.media.model.Video>> {
  val isLink = com.quantummpv.app.utils.storage.FolderDeletion::isLink
  if (!root.isDirectory || isLink(root)) return emptyMap()
  val base = runCatching { root.canonicalFile }.getOrNull() ?: return emptyMap()
  return root
    .walkTopDown()
    .onEnter { it == root || (!it.isHidden && !isLink(it)) }
    .mapNotNull { file ->
      val ext = file.extension.lowercase(java.util.Locale.ROOT)
      val carried =
        file.isFile && !file.isHidden && !isLink(file) &&
          (
            ext == "zip" || ext in com.quantummpv.app.domain.media.LocalImages.EXTENSIONS ||
              ext in com.quantummpv.app.utils.storage.FileTypeUtils.VIDEO_EXTENSIONS ||
              ext in com.quantummpv.app.utils.storage.FileTypeUtils.AUDIO_EXTENSIONS
          )
      // Paths stay as the browser shows them (history keys on them); only the containment check uses real paths.
      file.takeIf { carried && runCatching { isWithin(it.canonicalFile.parentFile!!, base) }.getOrDefault(false) }
    }.groupBy(
      { it.parentFile!!.relativeTo(root).path },
      { file ->
        val ext = file.extension.lowercase(java.util.Locale.ROOT)
        com.quantummpv.app.domain.media.plainFileVideo(
          file,
          android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream",
        )
      },
    )
}

private fun isWithin(
  file: File,
  folder: File,
): Boolean = generateSequence(file) { it.parentFile }.any { it == folder }

/** True when [destination] is [source] or inside it, where a folder copy or move would write into what it reads. */
internal fun isTransferIntoItself(
  destination: File,
  source: File,
): Boolean = runCatching { isWithin(destination.canonicalFile, source.canonicalFile) }.getOrDefault(true)

/** The folders to create below a destination for one [transferContents] group: the selected folder, then the group path. */
internal fun transferFolderNames(
  folderName: String,
  relative: String,
): List<String> = listOf(folderName) + relative.split(File.separatorChar).filter { it.isNotEmpty() }

/**
 * Plays a list of videos as a playlist
 */
private fun playVideosAsPlaylist(
  context: Context,
  videos: List<com.quantummpv.app.domain.media.model.Video>,
) {
  if (videos.isEmpty()) return

  if (videos.size == 1) {
    // Single video - play normally
    MediaUtils.playFile(videos.first(), context)
  } else {
    MediaUtils.playFiles(videos, context)
  }
}

@Composable
private fun FileSystemBrowserContent(
  listState: LazyListState,
  gridState: LazyGridState,
  items: List<FileSystemItem>,
  videoFilesWithPlayback: Map<Long, Float>,
  newVideoIds: Set<Long>,
  watchedVideoIds: Set<Long>,
  isLoading: Boolean,
  isRefreshing: androidx.compose.runtime.MutableState<Boolean>,
  error: String?,
  isAtRoot: Boolean,
  breadcrumbs: List<com.quantummpv.app.domain.browser.PathComponent>,
  playlistMode: Boolean,
  itemsWereDeletedOrMoved: Boolean,
  showSubtitleIndicator: Boolean,
  navigationBarHeight: Dp,
  onRefresh: suspend () -> Unit,
  onFolderClick: (FileSystemItem.Folder) -> Unit,
  onFolderLongClick: (FileSystemItem.Folder) -> Unit,
  onVideoClick: (FileSystemItem.VideoFile) -> Unit,
  onVideoLongClick: (FileSystemItem.VideoFile) -> Unit,
  onWatchedChange: ((FileSystemItem.VideoFile, Boolean) -> Unit)? = null,
  onRename: ((com.quantummpv.app.domain.media.model.Video) -> Unit)? = null,
  onDelete: ((com.quantummpv.app.domain.media.model.Video) -> Unit)? = null,
  onBreadcrumbClick: (com.quantummpv.app.domain.browser.PathComponent) -> Unit,
  selectionManager: com.quantummpv.app.ui.browser.selection.SelectionManager<FileSystemItem, String>,
  modifier: Modifier = Modifier,
  isInSelectionMode: Boolean = false,
) {
  val gesturePreferences = koinInject<GesturePreferences>()
  val browserPreferences = koinInject<BrowserPreferences>()
  val appearancePreferences = koinInject<AppearancePreferences>()
  val thumbnailRepository = koinInject<com.quantummpv.app.domain.thumbnail.ThumbnailRepository>()
  val tapThumbnailToSelect by gesturePreferences.tapThumbnailToSelect.collectAsState()
  val showVideoThumbnails by browserPreferences.showVideoThumbnails.collectAsState()
  val unlimitedNameLines by appearancePreferences.unlimitedNameLines.collectAsState()
  val showSizeChip by browserPreferences.showSizeChip.collectAsState()
  val showResolutionChip by browserPreferences.showResolutionChip.collectAsState()
  val showFramerateInResolution by browserPreferences.showFramerateInResolution.collectAsState()
  val showProgressBar by browserPreferences.showProgressBar.collectAsState()
  val grayscaleWatchedThumbnails by browserPreferences.grayscaleWatchedThumbnails.collectAsState()
  val showDateChip by browserPreferences.showDateChip.collectAsState()
  val showCodecSupportIndicator by browserPreferences.showCodecSupportIndicator.collectAsState()
  val showUnplayedOldVideoLabel by appearancePreferences.showUnplayedOldVideoLabel.collectAsState()
  val unplayedOldVideoDays by appearancePreferences.unplayedOldVideoDays.collectAsState()
  val showExtensionField by browserPreferences.showExtensionField.collectAsState()
  val showDurationField by browserPreferences.showDurationField.collectAsState()
  val centerGridTitles by browserPreferences.centerGridTitles.collectAsState()
  val thumbnailQuality by browserPreferences.thumbnailQuality.collectAsState()
  val thumbnailGenerator by browserPreferences.thumbnailGenerator.collectAsState()
  val videoCardUiConfig =
    remember(
      unlimitedNameLines,
      showVideoThumbnails,
      showSizeChip,
      showResolutionChip,
      showFramerateInResolution,
      showProgressBar,
      grayscaleWatchedThumbnails,
      showDateChip,
      showUnplayedOldVideoLabel,
      unplayedOldVideoDays,
      showExtensionField,
      showDurationField,
      centerGridTitles,
      showCodecSupportIndicator,
      thumbnailQuality,
      thumbnailGenerator,
    ) {
      VideoCardUiConfig(
        unlimitedNameLines = unlimitedNameLines,
        showThumbnails = showVideoThumbnails,
        showSizeChip = showSizeChip,
        showResolutionChip = showResolutionChip,
        showFramerateInResolution = showFramerateInResolution,
        showCodecSupportIndicator = showCodecSupportIndicator,
        showProgressBar = showProgressBar,
        grayscaleWatchedThumbnails = grayscaleWatchedThumbnails,
        showDateChip = showDateChip,
        showUnplayedOldVideoLabel = showUnplayedOldVideoLabel,
        unplayedOldVideoDays = unplayedOldVideoDays,
        showExtensionField = showExtensionField,
        showDurationField = showDurationField,
        centerGridTitles = centerGridTitles,
        thumbnailQuality = thumbnailQuality,
        thumbnailGenerator = thumbnailGenerator,
      )
    }

  // Calculate thumbnail dimensions for list mode
  val thumbWidthDp = 160.dp
  val density = androidx.compose.ui.platform.LocalDensity.current
  val aspect = 16f / 9f
  val thumbWidthPx = with(density) { thumbWidthDp.roundToPx() }
  val thumbHeightPx = ((thumbWidthPx.toFloat() / aspect).toInt())

  val folders = items.filterIsInstance<FileSystemItem.Folder>()
  val videoFiles = items.filterIsInstance<FileSystemItem.VideoFile>()
  val videos = videoFiles.map { it.video }

  // Create a unique folderId based on the current directories
  val folderId =
    remember(folders, isAtRoot, breadcrumbs) {
      if (isAtRoot && breadcrumbs.isEmpty()) {
        "filesystem_root"
      } else {
        breadcrumbs.lastOrNull()?.fullPath ?: "filesystem_${breadcrumbs.size}"
      }
    }

  when {
    isLoading -> {
      LoadingState(
        icon = Icons.RoundedFilled.Folder,
        title = stringResource(R.string.ui_scanning_for_videos),
        message = stringResource(R.string.loading_state_scanning_message),
        // LoadingState already keeps its content clear of the bottom navigation, as on Folders.
        modifier = modifier.fillMaxSize(),
      )
    }

    error != null -> {
      Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        EmptyState(
          icon = Icons.RoundedFilled.Folder,
          title = stringResource(R.string.ui_error_loading_directory),
          message = error,
        )
      }
    }

    items.isEmpty() && itemsWereDeletedOrMoved && !isAtRoot -> {
      Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        EmptyState(
          icon = Icons.RoundedFilled.FolderOpen,
          title = stringResource(R.string.ui_empty_folder),
          message = "This folder contains no videos or subfolders",
        )
      }
    }

    else -> {
      // Unified thumbnail generation - starts with initial batch and continues as needed
      // This avoids the overhead of multiple conflicting LaunchedEffect calls
      LaunchedEffect(folderId, showVideoThumbnails, thumbWidthPx, thumbHeightPx, videos.size, thumbnailGenerator) {
        if (showVideoThumbnails && videos.isNotEmpty()) {
          // Start with all videos - the ThumbnailRepository will handle batching internally
          // This avoids redundant job restarts when scrolling
          thumbnailRepository.startFolderThumbnailGeneration(
            folderId = folderId,
            videos = videos,
            widthPx = thumbWidthPx,
            heightPx = thumbHeightPx,
          )
        }
      }

      // Only show scrollbar if list has more than 20 items
      val hasEnoughItems = items.size > 20

      // Animate scrollbar alpha
      val scrollbarAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (hasEnoughItems) 1f else 0f,
        animationSpec =
          androidx.compose.animation.core.spring(
            dampingRatio = com.quantummpv.app.ui.theme.AppMotion.Effect.Alpha.dampingRatio,
            stiffness = com.quantummpv.app.ui.theme.AppMotion.Effect.Alpha.stiffness,
          ),
        label = "scrollbarAlpha",
      )

      val mediaLayoutMode by browserPreferences.mediaLayoutMode.collectAsState()
      val isGridMode = mediaLayoutMode == com.quantummpv.app.preferences.MediaLayoutMode.GRID

      val folderItems = remember(items) { items.filterIsInstance<FileSystemItem.Folder>() }
      val videoItems = remember(items) { items.filterIsInstance<FileSystemItem.VideoFile>() }

      PullRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        listState = listState,
        // onRefresh already waits for the scan to publish, so no extra hold on the indicator.
        delayAfterRefresh = 0L,
        modifier = modifier.fillMaxSize(),
      ) {
        Box(
          modifier = Modifier.fillMaxSize(),
        ) {
          if (isGridMode) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
              val spansInfo =
                calculateResponsiveGridSpans(
                  maxWidth = maxWidth,
                  isGridMode = true,
                )

              LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(spansInfo.spans),
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                  PaddingValues(
                    start = 8.dp,
                    end = 8.dp,
                    bottom = navigationBarHeight,
                  ),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                // Breadcrumb navigation (if not at root)
                if (!isAtRoot && breadcrumbs.isNotEmpty()) {
                  item(span = { GridItemSpan(maxLineSpan) }) {
                    com.quantummpv.app.ui.browser.filesystem.BreadcrumbNavigation(
                      breadcrumbs = breadcrumbs,
                      onBreadcrumbClick = onBreadcrumbClick,
                    )
                  }
                }

                // Folders first
                items(
                  items = folderItems,
                  key = { it.path },
                  contentType = { "folder_item" },
                  span = { GridItemSpan(spansInfo.folderSpan) },
                ) { folder ->
                  val folderModel =
                    com.quantummpv.app.domain.media.model.VideoFolder(
                      bucketId = folder.path,
                      name = folder.name,
                      path = folder.path,
                      videoCount = folder.videoCount,
                      totalSize = folder.totalSize,
                      totalDuration = folder.totalDuration,
                      lastModified = folder.lastModified / 1000,
                    )

                  FolderCard(
                    folder = folderModel,
                    isSelected = selectionManager.isSelected(folder),
                    isRecentlyPlayed = false,
                    onClick = { onFolderClick(folder) },
                    onLongClick = { onFolderLongClick(folder) },
                    onThumbClick =
                      if (tapThumbnailToSelect) {
                        { selectionManager.toggle(folder) }
                      } else {
                        { onFolderClick(folder) }
                      },
                    newVideoCount = folder.newCount,
                    isGridMode = true,
                  )
                }

                // Videos second
                items(
                  items = videoItems,
                  key = { "${it.video.id}_${it.video.path}" },
                  contentType = { "video_item" },
                  span = { GridItemSpan(spansInfo.videoSpan) },
                ) { videoFile ->
                  SwipeableVideoActions(
                    itemKey = videoFile.video.path,
                    enabled = !isInSelectionMode && onWatchedChange != null,
                    isWatched = watchedVideoIds.contains(videoFile.video.id),
                    onWatchedChange = { watched -> onWatchedChange?.invoke(videoFile, watched) },
                    onRename = { onRename?.invoke(videoFile.video) },
                    onDelete = { onDelete?.invoke(videoFile.video) },
                  ) {
                    VideoCard(
                      video = videoFile.video,
                      progressPercentage = videoFilesWithPlayback[videoFile.video.id],
                      isRecentlyPlayed = false,
                      isSelected = selectionManager.isSelected(videoFile),
                      onClick = { onVideoClick(videoFile) },
                      onLongClick = { onVideoLongClick(videoFile) },
                      onThumbClick =
                        if (tapThumbnailToSelect) {
                          { selectionManager.toggle(videoFile) }
                        } else {
                          { onVideoClick(videoFile) }
                        },
                      isOldAndUnplayed = newVideoIds.contains(videoFile.video.id),
                      isWatched = watchedVideoIds.contains(videoFile.video.id),
                      isGridMode = true,
                      showSubtitleIndicator = showSubtitleIndicator,
                      overrideShowSizeChip = null,
                      overrideShowResolutionChip = null,
                      useFolderNameStyle = false,
                      uiConfig = videoCardUiConfig,
                    )
                  }
                }
              }

              if (hasEnoughItems && scrollbarAlpha > 0.01f) {
                val scrollbarLabels =
                  remember(folderItems, videoItems, isAtRoot, breadcrumbs) {
                    buildList<String?> {
                      if (!isAtRoot && breadcrumbs.isNotEmpty()) add(null)
                      folderItems.forEach { add(it.name) }
                      videoItems.forEach { add(it.video.displayName) }
                    }
                  }

                ExpressiveScrollBar(
                  gridState = gridState,
                  dragLabelProvider = { index ->
                    fastScrollGlyph(scrollbarLabels.getOrNull(index))
                  },
                  modifier =
                    Modifier
                      .align(Alignment.CenterEnd)
                      .padding(end = 2.dp, top = 6.dp, bottom = navigationBarHeight + 6.dp)
                      .graphicsLayer { alpha = scrollbarAlpha },
                )
              }
            }
          } else {
            LazyColumn(
              state = listState,
              modifier = Modifier.fillMaxSize(),
              contentPadding =
                PaddingValues(
                  start = 8.dp,
                  end = 8.dp,
                  bottom = navigationBarHeight,
                ),
            ) {
              // Breadcrumb navigation (if not at root)
              if (!isAtRoot && breadcrumbs.isNotEmpty()) {
                item {
                  com.quantummpv.app.ui.browser.filesystem.BreadcrumbNavigation(
                    breadcrumbs = breadcrumbs,
                    onBreadcrumbClick = onBreadcrumbClick,
                  )
                }
              }

              // Folders first
              items(
                items = folderItems,
                key = { it.path },
                contentType = { "folder_item" },
              ) { folder ->
                val folderModel =
                  com.quantummpv.app.domain.media.model.VideoFolder(
                    bucketId = folder.path,
                    name = folder.name,
                    path = folder.path,
                    videoCount = folder.videoCount,
                    totalSize = folder.totalSize,
                    totalDuration = folder.totalDuration,
                    lastModified = folder.lastModified / 1000,
                  )

                FolderCard(
                  folder = folderModel,
                  isSelected = selectionManager.isSelected(folder),
                  isRecentlyPlayed = false,
                  onClick = { onFolderClick(folder) },
                  onLongClick = { onFolderLongClick(folder) },
                  onThumbClick =
                    if (tapThumbnailToSelect) {
                      { selectionManager.toggle(folder) }
                    } else {
                      { onFolderClick(folder) }
                    },
                  newVideoCount = folder.newCount,
                  isGridMode = false,
                )
              }

              // Videos second
              items(
                items = videoItems,
                key = { "${it.video.id}_${it.video.path}" },
                contentType = { "video_item" },
              ) { videoFile ->
                SwipeableVideoActions(
                  itemKey = videoFile.video.path,
                  enabled = !isInSelectionMode && onWatchedChange != null,
                  isWatched = watchedVideoIds.contains(videoFile.video.id),
                  onWatchedChange = { watched -> onWatchedChange?.invoke(videoFile, watched) },
                  onRename = { onRename?.invoke(videoFile.video) },
                  onDelete = { onDelete?.invoke(videoFile.video) },
                ) {
                  VideoCard(
                    video = videoFile.video,
                    progressPercentage = videoFilesWithPlayback[videoFile.video.id],
                    isRecentlyPlayed = false,
                    isSelected = selectionManager.isSelected(videoFile),
                    onClick = { onVideoClick(videoFile) },
                    onLongClick = { onVideoLongClick(videoFile) },
                    onThumbClick =
                      if (tapThumbnailToSelect) {
                        { selectionManager.toggle(videoFile) }
                      } else {
                        { onVideoClick(videoFile) }
                      },
                    isOldAndUnplayed = newVideoIds.contains(videoFile.video.id),
                    isWatched = watchedVideoIds.contains(videoFile.video.id),
                    isGridMode = false,
                    showSubtitleIndicator = showSubtitleIndicator,
                    overrideShowSizeChip = null,
                    overrideShowResolutionChip = null,
                    useFolderNameStyle = false,
                    uiConfig = videoCardUiConfig,
                  )
                }
              }
            }

            if (hasEnoughItems && scrollbarAlpha > 0.01f) {
              val scrollbarLabels =
                remember(items, isAtRoot, breadcrumbs) {
                  buildList<String?> {
                    if (!isAtRoot && breadcrumbs.isNotEmpty()) add(null)
                    items.filterIsInstance<FileSystemItem.Folder>().forEach { add(it.name) }
                    items.filterIsInstance<FileSystemItem.VideoFile>().forEach { add(it.video.displayName) }
                  }
                }

              ExpressiveScrollBar(
                listState = listState,
                dragLabelProvider = { index ->
                  fastScrollGlyph(scrollbarLabels.getOrNull(index))
                },
                modifier =
                  Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp, top = 6.dp, bottom = navigationBarHeight + 6.dp)
                    .graphicsLayer { alpha = scrollbarAlpha },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun FileSystemSearchContent(
  listState: LazyListState,
  gridState: LazyGridState,
  searchQuery: String,
  searchResults: List<FileSystemItem>,
  isLoading: Boolean,
  videoFilesWithPlayback: Map<Long, Float>,
  newVideoIds: Set<Long>,
  watchedVideoIds: Set<Long>,
  showSubtitleIndicator: Boolean,
  isAtRoot: Boolean,
  navigationBarHeight: Dp,
  isFabVisible: androidx.compose.runtime.MutableState<Boolean>, // Add FAB visibility state
  onVideoClick: (com.quantummpv.app.domain.media.model.Video) -> Unit,
  onFolderClick: (FileSystemItem.Folder) -> Unit,
  modifier: Modifier = Modifier,
) {
  val gesturePreferences = koinInject<GesturePreferences>()
  val browserPreferences = koinInject<BrowserPreferences>()
  val appearancePreferences = koinInject<AppearancePreferences>()
  val tapThumbnailToSelect by gesturePreferences.tapThumbnailToSelect.collectAsState()
  val showVideoThumbnails by browserPreferences.showVideoThumbnails.collectAsState()
  val showSizeChip by browserPreferences.showSizeChip.collectAsState()
  val showResolutionChip by browserPreferences.showResolutionChip.collectAsState()
  val showFramerateInResolution by browserPreferences.showFramerateInResolution.collectAsState()
  val showProgressBar by browserPreferences.showProgressBar.collectAsState()
  val grayscaleWatchedThumbnails by browserPreferences.grayscaleWatchedThumbnails.collectAsState()
  val showDateChip by browserPreferences.showDateChip.collectAsState()
  val showCodecSupportIndicator by browserPreferences.showCodecSupportIndicator.collectAsState()
  val unlimitedNameLines by appearancePreferences.unlimitedNameLines.collectAsState()
  val showUnplayedOldVideoLabel by appearancePreferences.showUnplayedOldVideoLabel.collectAsState()
  val unplayedOldVideoDays by appearancePreferences.unplayedOldVideoDays.collectAsState()
  val showExtensionField by browserPreferences.showExtensionField.collectAsState()
  val showDurationField by browserPreferences.showDurationField.collectAsState()
  val centerGridTitles by browserPreferences.centerGridTitles.collectAsState()
  val thumbnailQuality by browserPreferences.thumbnailQuality.collectAsState()
  val thumbnailGenerator by browserPreferences.thumbnailGenerator.collectAsState()
  val videoCardUiConfig =
    remember(
      unlimitedNameLines,
      showVideoThumbnails,
      showSizeChip,
      showResolutionChip,
      showFramerateInResolution,
      showProgressBar,
      grayscaleWatchedThumbnails,
      showDateChip,
      showUnplayedOldVideoLabel,
      unplayedOldVideoDays,
      showExtensionField,
      showDurationField,
      centerGridTitles,
      showCodecSupportIndicator,
      thumbnailQuality,
      thumbnailGenerator,
    ) {
      VideoCardUiConfig(
        unlimitedNameLines = unlimitedNameLines,
        showThumbnails = showVideoThumbnails,
        showSizeChip = showSizeChip,
        showResolutionChip = showResolutionChip,
        showFramerateInResolution = showFramerateInResolution,
        showCodecSupportIndicator = showCodecSupportIndicator,
        showProgressBar = showProgressBar,
        grayscaleWatchedThumbnails = grayscaleWatchedThumbnails,
        showDateChip = showDateChip,
        showUnplayedOldVideoLabel = showUnplayedOldVideoLabel,
        unplayedOldVideoDays = unplayedOldVideoDays,
        showExtensionField = showExtensionField,
        showDurationField = showDurationField,
        centerGridTitles = centerGridTitles,
        thumbnailQuality = thumbnailQuality,
        thumbnailGenerator = thumbnailGenerator,
      )
    }

  val mediaLayoutMode by browserPreferences.mediaLayoutMode.collectAsState()
  val isGridMode = mediaLayoutMode == com.quantummpv.app.preferences.MediaLayoutMode.GRID
  val searchFolders =
    remember(searchResults) {
      searchResults.filterIsInstance<FileSystemItem.Folder>().distinctBy { it.path }
    }
  val searchVideos =
    remember(searchResults) {
      searchResults.filterIsInstance<FileSystemItem.VideoFile>().distinctBy { it.video.id }
    }
  val scrollbarLabels =
    remember(searchFolders, searchVideos) {
      buildList<String?> {
        searchFolders.forEach { add(it.name) }
        searchVideos.forEach { add(it.video.displayName) }
      }
    }

  // Keep high-frequency scroll reads out of composition in large search result sets.
  LaunchedEffect(isGridMode, listState, gridState) {
    var previousIndex = if (isGridMode) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
    var previousOffset =
      if (isGridMode) gridState.firstVisibleItemScrollOffset else listState.firstVisibleItemScrollOffset

    snapshotFlow {
      if (isGridMode) {
        gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
      } else {
        listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
      }
    }.distinctUntilChanged()
      .collect { (currentIndex, currentOffset) ->
        if (currentIndex == 0 && currentOffset == 0) {
          isFabVisible.value = true
        } else {
          val isScrollingDown =
            if (currentIndex != previousIndex) {
              currentIndex > previousIndex
            } else {
              currentOffset > previousOffset
            }
          isFabVisible.value = !isScrollingDown
        }
        previousIndex = currentIndex
        previousOffset = currentOffset
      }
  }

  Box(modifier = modifier.fillMaxSize()) {
    when {
      isLoading -> {
        Box(
          modifier =
            Modifier
              .fillMaxSize()
              .padding(bottom = 80.dp),
          // Account for bottom navigation bar
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            CircularProgressIndicator(
              modifier = Modifier.size(48.dp),
              color = MaterialTheme.colorScheme.primary,
            )
            Text(
              text = if (isAtRoot) "Searching all storage volumes..." else "Searching...",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      searchResults.isEmpty() && searchQuery.isNotBlank() -> {
        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.Center,
        ) {
          EmptyState(
            icon = Icons.RoundedFilled.Search,
            title = stringResource(R.string.ui_no_results_found),
            message = "No files or folders match \"$searchQuery\"",
          )
        }
      }

      else -> {
        Box(
          modifier = Modifier.fillMaxSize(),
        ) {
          if (isGridMode) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
              val spansInfo =
                calculateResponsiveGridSpans(
                  maxWidth = maxWidth,
                  isGridMode = true,
                )

              LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(spansInfo.spans),
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                  PaddingValues(
                    start = 8.dp,
                    end = 8.dp,
                    top = 12.dp,
                    bottom = navigationBarHeight,
                  ),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                // Folders first
                items(
                  items = searchFolders,
                  key = { "search_folder_${it.path}" },
                  contentType = { "folder_item" },
                  span = { GridItemSpan(spansInfo.folderSpan) },
                ) { folder ->
                  val folderModel =
                    com.quantummpv.app.domain.media.model.VideoFolder(
                      bucketId = folder.path,
                      name = folder.name,
                      path = folder.path,
                      videoCount = folder.videoCount,
                      totalSize = folder.totalSize,
                      totalDuration = folder.totalDuration,
                      lastModified = folder.lastModified / 1000,
                    )

                  FolderCard(
                    folder = folderModel,
                    isSelected = false,
                    isRecentlyPlayed = false,
                    onClick = { onFolderClick(folder) },
                    onLongClick = { },
                    onThumbClick = { onFolderClick(folder) },
                    newVideoCount = folder.newCount,
                    isGridMode = true,
                  )
                }

                // Videos second
                items(
                  items = searchVideos,
                  key = { "search_video_${it.video.id}_${it.video.path}" },
                  contentType = { "video_item" },
                  span = { GridItemSpan(spansInfo.videoSpan) },
                ) { videoFile ->
                  VideoCard(
                    video = videoFile.video,
                    progressPercentage = videoFilesWithPlayback[videoFile.video.id],
                    isRecentlyPlayed = false,
                    isSelected = false,
                    onClick = { onVideoClick(videoFile.video) },
                    onLongClick = { },
                    onThumbClick = { onVideoClick(videoFile.video) },
                    isOldAndUnplayed = newVideoIds.contains(videoFile.video.id),
                    isWatched = watchedVideoIds.contains(videoFile.video.id),
                    isGridMode = true,
                    showSubtitleIndicator = showSubtitleIndicator,
                    overrideShowSizeChip = null,
                    overrideShowResolutionChip = null,
                    useFolderNameStyle = false,
                    uiConfig = videoCardUiConfig,
                  )
                }
              }

              if (scrollbarLabels.size > 20) {
                ExpressiveScrollBar(
                  gridState = gridState,
                  dragLabelProvider = { index ->
                    fastScrollGlyph(scrollbarLabels.getOrNull(index))
                  },
                  modifier =
                    Modifier
                      .align(Alignment.CenterEnd)
                      .padding(end = 2.dp, top = 6.dp, bottom = navigationBarHeight + 6.dp),
                )
              }
            }
          } else {
            // Content extends full height for transparency
            LazyColumn(
              state = listState,
              modifier = Modifier.fillMaxSize(),
              contentPadding =
                PaddingValues(
                  start = 8.dp,
                  end = 8.dp,
                  top = 12.dp,
                  bottom = navigationBarHeight,
                ),
            ) {
              // Folders first
              items(
                items = searchFolders,
                key = { "search_folder_${it.path}" },
                contentType = { "folder_item" },
              ) { folder ->
                val folderModel =
                  com.quantummpv.app.domain.media.model.VideoFolder(
                    bucketId = folder.path,
                    name = folder.name,
                    path = folder.path,
                    videoCount = folder.videoCount,
                    totalSize = folder.totalSize,
                    totalDuration = folder.totalDuration,
                    lastModified = folder.lastModified / 1000,
                  )

                FolderCard(
                  folder = folderModel,
                  isSelected = false,
                  isRecentlyPlayed = false,
                  onClick = { onFolderClick(folder) },
                  onLongClick = { },
                  onThumbClick = { onFolderClick(folder) },
                  newVideoCount = folder.newCount,
                  isGridMode = false,
                )
              }

              // Videos second
              items(
                items = searchVideos,
                key = { "search_video_${it.video.id}_${it.video.path}" },
                contentType = { "video_item" },
              ) { videoFile ->
                VideoCard(
                  video = videoFile.video,
                  progressPercentage = videoFilesWithPlayback[videoFile.video.id],
                  isRecentlyPlayed = false,
                  isSelected = false,
                  onClick = { onVideoClick(videoFile.video) },
                  onLongClick = { },
                  onThumbClick = { onVideoClick(videoFile.video) },
                  isOldAndUnplayed = newVideoIds.contains(videoFile.video.id),
                  isWatched = watchedVideoIds.contains(videoFile.video.id),
                  isGridMode = false,
                  showSubtitleIndicator = showSubtitleIndicator,
                  overrideShowSizeChip = null,
                  overrideShowResolutionChip = null,
                  useFolderNameStyle = false,
                  uiConfig = videoCardUiConfig,
                )
              }
            }

            if (scrollbarLabels.size > 20) {
              ExpressiveScrollBar(
                listState = listState,
                dragLabelProvider = { index ->
                  fastScrollGlyph(scrollbarLabels.getOrNull(index))
                },
                modifier =
                  Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp, top = 6.dp, bottom = navigationBarHeight + 6.dp),
              )
            }
          }
        }
      }
    }
  }
}
