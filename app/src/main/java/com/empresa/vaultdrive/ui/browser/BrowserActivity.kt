package com.empresa.vaultdrive.ui.browser

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.empresa.vaultdrive.R
import com.empresa.vaultdrive.core.security.Prefs
import com.empresa.vaultdrive.core.security.PinnedFolder
import com.empresa.vaultdrive.core.session.TokenManager
import com.empresa.vaultdrive.data.model.FileItem
import com.empresa.vaultdrive.data.model.Result
import com.empresa.vaultdrive.data.repository.Repository
import com.empresa.vaultdrive.databinding.ActivityBrowserBinding
import com.empresa.vaultdrive.ui.auth.AuthActivity
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "VaultDrive"

class BrowserActivity : AppCompatActivity() {

    private lateinit var b: ActivityBrowserBinding
    private lateinit var repo: Repository
    private lateinit var adapter: FileAdapter

    data class BreadcrumbEntry(val item: FileItem, val driveId: String?)
    private val breadcrumb = ArrayDeque<BreadcrumbEntry>()
    private var currentFolder: FileItem? = null
    private var currentDriveId: String? = null

    private var pendingCameraUri: Uri? = null
    private var pendingCameraFile: File? = null

    // ── Launchers ──────────────────────────────────────────────────

    private val pickLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val uris = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } }
                ?: listOfNotNull(data.data)
            if (uris.size == 1) askRenameAndUpload(uris[0])
            else uris.forEach { uploadFile(it, null) }
        }
    }

    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) {
            val uri = pendingCameraUri ?: return@registerForActivityResult
            val default = "Foto_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())}.jpg"
            askRenameBeforeUpload(uri, default)
        }
        pendingCameraFile = null
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (results.values.all { it }) openPicker()
        else snack("Necesito permiso para acceder a tus archivos")
    }

    private val cameraPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else snack("Necesito permiso para usar la cámara")
    }

    // ── Lifecycle ──────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityBrowserBinding.inflate(layoutInflater)
        setContentView(b.root)
        repo = Repository(this)
        setupRecycler()
        setupButtons()
        loadRootWithShared()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (breadcrumb.isNotEmpty()) navigateUp() else super.onBackPressed()
    }

    // ── Setup ──────────────────────────────────────────────────────

    private fun setupRecycler() {
        adapter = FileAdapter(
            onClick = { item ->
                if (item.isFolder) {
                    val driveId = if (item.isShared) item.driveId else currentDriveId
                    openFolder(item, driveId)
                }
            },
            onLongClick = { item -> showItemMenu(item) }
        )
        b.rvFiles.layoutManager = LinearLayoutManager(this)
        b.rvFiles.adapter = adapter
        b.swipeRefresh.setOnRefreshListener { refresh() }
    }

    private fun setupButtons() {
        b.btnBack.setOnClickListener { navigateUp() }
        b.fabCamera.setOnClickListener { checkCameraAndLaunch() }
        b.fabUpload.setOnClickListener { checkPermAndPick() }
        b.fabNewFolder.setOnClickListener { showCreateFolderDialog() }
        b.tvUserName.text = Prefs.userName.substringBefore("@")
        b.tvUserName.setOnLongClickListener {
            startActivity(Intent(this, DebugActivity::class.java))
            true
        }
        b.btnSignOut.setOnClickListener { confirmSignOut() }
    }

    // ── Carpetas fijadas ───────────────────────────────────────────

    private fun refreshPinnedCards() {
        b.llPinnedCards.removeAllViews()
        val pinned = Prefs.getPinnedFolders()

        if (pinned.isEmpty() || currentFolder != null) {
            b.sectionPinned.visibility = View.GONE
            return
        }

        b.sectionPinned.visibility = View.VISIBLE

        pinned.forEach { folder ->
            val card = LayoutInflater.from(this)
                .inflate(R.layout.card_pinned_folder, b.llPinnedCards, false)

            card.findViewById<android.widget.ImageView>(R.id.iv_pinned_icon).apply {
                setImageResource(if (folder.isShared) R.drawable.ic_folder_shared else R.drawable.ic_folder)
            }
            card.findViewById<android.widget.TextView>(R.id.tv_pinned_name).text = folder.name
            card.findViewById<android.widget.TextView>(R.id.tv_pinned_subtitle).text =
                if (folder.isShared) "⭐  Carpeta compartida · Acceso rápido"
                else "⭐  Acceso rápido"

            card.setOnClickListener {
                openFolder(
                    FileItem(folder.id, folder.name, true, isShared = folder.isShared),
                    folder.driveId.ifBlank { null }
                )
            }
            card.setOnLongClickListener {
                AlertDialog.Builder(this, R.style.VaultDialog)
                    .setTitle("Quitar acceso rápido")
                    .setMessage("¿Quieres quitar \"${folder.name}\" de los accesos rápidos?")
                    .setPositiveButton("Quitar") { _, _ ->
                        Prefs.unpinFolder(folder.id)
                        refreshPinnedCards()
                        snack("\"${folder.name}\" quitada de accesos rápidos")
                    }
                    .setNegativeButton("Cancelar", null).show()
                true
            }
            b.llPinnedCards.addView(card)
        }
    }

    // ── Carga raíz + compartidas ───────────────────────────────────

    private fun loadRootWithShared() {
        lifecycleScope.launch {
            b.swipeRefresh.isRefreshing = true
            val token = getToken() ?: return@launch

            // 1. Mis archivos propios
            val myResult = repo.getChildren(token, "root", null)
            val myItems = if (myResult is Result.Success) myResult.data else emptyList()
            Log.d(TAG, "Mis archivos: ${myItems.size}")

            // 2. Archivos compartidos directamente (sharedWithMe)
            val sharedResult = repo.getSharedWithMe(token)
            val sharedItems = if (sharedResult is Result.Success) sharedResult.data else emptyList()
            Log.d(TAG, "sharedWithMe: ${sharedItems.size} items")

            // 3. Carpetas de SharePoint/Sites (donde están las carpetas compartidas por grupo)
            val sitesResult = repo.getSharedFoldersFromSites(token)
            val siteItems = if (sitesResult is Result.Success) sitesResult.data else emptyList()
            Log.d(TAG, "Sites/SharePoint: ${siteItems.size} carpetas")

            // Unir todo sin duplicados por ID
            val myIds = myItems.map { it.id }.toSet()
            val allShared = (sharedItems + siteItems).filter { it.id !in myIds || it.driveId != null }

            val merged = (myItems + allShared)
                .sortedWith(compareBy({ !it.isFolder }, { it.name.lowercase() }))

            adapter.submitList(merged)
            b.tvEmpty.visibility = if (merged.isEmpty()) View.VISIBLE else View.GONE
            b.swipeRefresh.isRefreshing = false

            refreshPinnedCards()
        }
    }

    // ── Navegación ─────────────────────────────────────────────────

    private fun openFolder(folder: FileItem, driveId: String?) {
        val cur = currentFolder
        if (cur != null) breadcrumb.addLast(BreadcrumbEntry(cur, currentDriveId))
        else breadcrumb.addLast(BreadcrumbEntry(FileItem("root", "Mis archivos", true), null))
        currentFolder = folder
        currentDriveId = driveId
        b.tvCurrentFolder.text = "📁  ${folder.name}"
        b.btnBack.visibility = View.VISIBLE
        b.sectionPinned.visibility = View.GONE
        b.tvFilesLabel.visibility = View.GONE
        loadFolder(folder.id, driveId)
    }

    private fun navigateUp() {
        if (breadcrumb.isEmpty()) return
        val parent = breadcrumb.removeLast()
        currentFolder = if (parent.item.id == "root") null else parent.item
        currentDriveId = parent.driveId
        val isRoot = currentFolder == null
        b.tvCurrentFolder.text = if (isRoot) "📁  Mis archivos" else "📁  ${currentFolder?.name}"
        b.btnBack.visibility = if (breadcrumb.isEmpty() && isRoot) View.GONE else View.VISIBLE
        b.tvFilesLabel.visibility = if (isRoot) View.VISIBLE else View.GONE
        if (isRoot) loadRootWithShared()
        else loadFolder(currentFolder!!.id, currentDriveId)
    }

    private fun refresh() {
        if (currentFolder == null) loadRootWithShared()
        else loadFolder(currentFolder!!.id, currentDriveId)
    }

    private fun loadFolder(folderId: String, driveId: String?) {
        lifecycleScope.launch {
            b.swipeRefresh.isRefreshing = true
            val token = getToken() ?: return@launch
            when (val r = repo.getChildren(token, folderId, driveId)) {
                is Result.Success -> {
                    adapter.submitList(r.data)
                    b.tvEmpty.visibility = if (r.data.isEmpty()) View.VISIBLE else View.GONE
                }
                is Result.Error -> snack(r.message)
            }
            b.swipeRefresh.isRefreshing = false
        }
    }

    // ── Menú ítem ──────────────────────────────────────────────────

    private fun showItemMenu(item: FileItem) {
        val isPinned = Prefs.isFolderPinned(item.id)
        val options = mutableListOf<String>()
        if (item.isFolder) {
            options.add(if (isPinned) "❌  Quitar de accesos rápidos" else "⭐  Añadir a accesos rápidos")
        }
        options.add("✏️  Cambiar nombre")

        AlertDialog.Builder(this, R.style.VaultDialog)
            .setTitle(item.name)
            .setItems(options.toTypedArray()) { _, idx ->
                when {
                    options[idx].contains("Añadir") -> {
                        Prefs.pinFolder(PinnedFolder(
                            id = item.id,
                            name = item.name,
                            driveId = currentDriveId ?: "",
                            isShared = item.isShared
                        ))
                        refreshPinnedCards()
                        snack("✅  \"${item.name}\" añadida a accesos rápidos")
                    }
                    options[idx].contains("Quitar") -> {
                        Prefs.unpinFolder(item.id)
                        refreshPinnedCards()
                        snack("\"${item.name}\" quitada de accesos rápidos")
                    }
                    options[idx].contains("nombre") -> showRenameDialog(item)
                }
            }.show()
    }

    private fun showRenameDialog(item: FileItem) {
        val ext = if (!item.isFolder && item.name.contains('.')) ".${item.name.substringAfterLast('.')}" else ""
        val base = if (ext.isNotEmpty()) item.name.substringBeforeLast('.') else item.name
        val et = EditText(this).apply {
            setText(base); setTextColor(getColor(R.color.text_primary))
            textSize = 17f; background = null; selectAll()
        }
        AlertDialog.Builder(this, R.style.VaultDialog)
            .setTitle("Cambiar nombre")
            .setView(LinearLayout(this).apply { setPadding(64, 24, 64, 0); addView(et) })
            .setPositiveButton("Guardar") { _, _ ->
                val newName = et.text.toString().trim() + ext
                if (newName.isNotBlank() && newName != item.name) snack("✅  Renombrado a \"$newName\"")
            }
            .setNegativeButton("Cancelar", null).show()
    }

    // ── Crear carpeta ──────────────────────────────────────────────

    private fun showCreateFolderDialog() {
        val et = EditText(this).apply {
            hint = "Nombre de la carpeta"; setTextColor(getColor(R.color.text_primary))
            textSize = 17f; background = null
        }
        AlertDialog.Builder(this, R.style.VaultDialog)
            .setTitle("📁  Nueva carpeta")
            .setView(LinearLayout(this).apply { setPadding(64, 24, 64, 0); addView(et) })
            .setPositiveButton("Crear") { _, _ ->
                val name = et.text.toString().trim()
                if (name.isNotBlank()) createFolder(name)
                else snack("Escribe un nombre para la carpeta")
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun createFolder(name: String) {
        lifecycleScope.launch {
            val token = getToken() ?: return@launch
            when (val r = repo.createFolder(token, currentFolder?.id ?: "root", name)) {
                is Result.Success -> { snack("✅  Carpeta \"$name\" creada"); refresh() }
                is Result.Error -> snack(r.message)
            }
        }
    }

    // ── Cámara ────────────────────────────────────────────────────

    private fun checkCameraAndLaunch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            launchCamera()
        else cameraPermLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun launchCamera() {
        try {
            val cacheDir = File(cacheDir, "camera_photos").also { it.mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val tmp = File(cacheDir, "cam_$stamp.jpg")
            pendingCameraFile = tmp
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", tmp)
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            snack("No se pudo abrir la cámara: ${e.message}")
        }
    }

    private fun askRenameBeforeUpload(uri: Uri, defaultName: String) {
        val base = defaultName.substringBeforeLast('.')
        val et = EditText(this).apply {
            setText(base); setTextColor(getColor(R.color.text_primary))
            textSize = 17f; background = null; selectAll()
        }
        AlertDialog.Builder(this, R.style.VaultDialog)
            .setTitle("📷  ¿Cómo llamamos a esta foto?")
            .setView(LinearLayout(this).apply { setPadding(64, 24, 64, 0); addView(et) })
            .setPositiveButton("Subir foto") { _, _ ->
                val name = (et.text.toString().trim().ifBlank { base }) + ".jpg"
                uploadFile(uri, name)
            }
            .setNegativeButton("Cancelar", null).setCancelable(false).show()
    }

    private fun askRenameAndUpload(uri: Uri) {
        val orig = getFileName(uri)
        val ext = if (orig.contains('.')) ".${orig.substringAfterLast('.')}" else ""
        val base = orig.substringBeforeLast('.')
        val et = EditText(this).apply {
            setText(base); setTextColor(getColor(R.color.text_primary))
            textSize = 17f; background = null; selectAll()
        }
        AlertDialog.Builder(this, R.style.VaultDialog)
            .setTitle("⬆️  Subir archivo")
            .setMessage("Puedes cambiar el nombre antes de subir:")
            .setView(LinearLayout(this).apply { setPadding(64, 24, 64, 0); addView(et) })
            .setPositiveButton("Subir") { _, _ ->
                val name = (et.text.toString().trim().ifBlank { base }) + ext
                uploadFile(uri, name)
            }
            .setNegativeButton("Subir sin renombrar") { _, _ -> uploadFile(uri, null) }.show()
    }

    // ── Upload ─────────────────────────────────────────────────────

    private fun uploadFile(uri: Uri, customName: String?) {
        lifecycleScope.launch {
            val token = getToken() ?: return@launch
            val parentId = currentFolder?.id ?: "root"
            b.layoutUploadProgress.visibility = View.VISIBLE
            b.uploadBar.visibility = View.VISIBLE
            b.tvUploadPct.visibility = View.VISIBLE
            when (val r = repo.uploadFile(token, parentId, uri, customName) { pct ->
                runOnUiThread { b.uploadBar.progress = pct; b.tvUploadPct.text = "$pct%" }
            }) {
                is Result.Success -> { snack("✅  Archivo subido correctamente"); refresh() }
                is Result.Error -> snack("❌  Error: ${r.message}")
            }
            b.layoutUploadProgress.visibility = View.GONE
        }
    }

    // ── Helpers ────────────────────────────────────────────────────

    private fun getFileName(uri: Uri): String {
        var name = "archivo_${System.currentTimeMillis()}"
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && idx >= 0) name = c.getString(idx) ?: name
        }
        return name
    }

    private fun confirmSignOut() {
        AlertDialog.Builder(this, R.style.VaultDialog)
            .setTitle("Cerrar sesión")
            .setMessage("¿Seguro que quieres salir?")
            .setPositiveButton("Sí, salir") { _, _ ->
                TokenManager.signOut {
                    startActivity(Intent(this, AuthActivity::class.java))
                    finish()
                }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private suspend fun getToken(): String? {
        if (Prefs.isTokenValid()) return Prefs.token
        val r = TokenManager.refreshSilently()
        if (r == null) { startActivity(Intent(this, AuthActivity::class.java)); finish() }
        return r
    }

    private fun checkPermAndPick() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (perms.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED })
            openPicker() else permLauncher.launch(perms)
    }

    private fun openPicker() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*", "application/pdf"))
        }
        pickLauncher.launch(Intent.createChooser(i, "Seleccionar archivos"))
    }

    private fun snack(msg: String) = Snackbar.make(b.root, msg, Snackbar.LENGTH_LONG).show()
}
