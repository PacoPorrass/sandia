package com.empresa.vaultdrive.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.empresa.vaultdrive.data.api.OneDriveApi
import com.empresa.vaultdrive.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

private const val TAG = "VaultDrive"

class Repository(private val context: Context) {

    private val api = OneDriveApi.create()
    private val uploadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun bearer(t: String) = "Bearer $t"

    // ── Archivos propios ──────────────────────────────────────────

    suspend fun getChildren(token: String, folderId: String, driveId: String? = null): Result<List<FileItem>> =
        withContext(Dispatchers.IO) {
            try {
                val resp = if (!driveId.isNullOrBlank())
                    api.getChildrenByDrive(bearer(token), driveId, folderId)
                else
                    api.getChildren(bearer(token), folderId)
                if (resp.isSuccessful) {
                    val items = resp.body()?.value?.map { it.toFileItem() }
                        ?.sortedWith(compareBy({ !it.isFolder }, { it.name.lowercase() }))
                        ?: emptyList()
                    Result.Success(items)
                } else Result.Error("Error ${resp.code()}: ${resp.message()}")
            } catch (e: Exception) { Result.Error(e.message ?: "Error de red") }
        }

    // ── sharedWithMe — archivos compartidos directamente ──────────

    suspend fun getSharedWithMe(token: String): Result<List<FileItem>> =
        withContext(Dispatchers.IO) {
            try {
                val resp = api.getSharedWithMe(bearer(token))
                if (resp.isSuccessful) {
                    val items = resp.body()?.value?.map { it.toFileItem() }
                        ?.filter { it.name.isNotBlank() }
                        ?: emptyList()
                    Log.d(TAG, "sharedWithMe: ${items.size} items")
                    Result.Success(items)
                } else {
                    Log.e(TAG, "sharedWithMe error ${resp.code()}")
                    Result.Success(emptyList())
                }
            } catch (e: Exception) {
                Log.e(TAG, "sharedWithMe exc: ${e.message}")
                Result.Success(emptyList())
            }
        }

    // ── SharePoint Sites — aquí están las carpetas compartidas por grupo ──
    // Las carpetas "Archivos de Urban Construcción" y "PRUEBA1 - Documentos"
    // son bibliotecas de documentos de sitios SharePoint, no aparecen en sharedWithMe

    suspend fun getSharedFoldersFromSites(token: String): Result<List<FileItem>> =
        withContext(Dispatchers.IO) {
            val sharedFolders = mutableListOf<FileItem>()
            try {
                // Primero intentar followedSites (sites donde el usuario participa)
                val followedResp = api.getFollowedSites(bearer(token))
                val sites = if (followedResp.isSuccessful) {
                    followedResp.body()?.value ?: emptyList()
                } else {
                    // Fallback: buscar todos los sites del tenant
                    Log.d(TAG, "followedSites falló (${followedResp.code()}), buscando todos")
                    val allResp = api.getSites(bearer(token))
                    if (allResp.isSuccessful) allResp.body()?.value ?: emptyList()
                    else emptyList()
                }

                Log.d(TAG, "Sites encontrados: ${sites.size}")
                sites.forEach { Log.d(TAG, "  site: '${it.displayName}' id=${it.id}") }

                // Para cada site, obtener sus drives (document libraries)
                for (site in sites) {
                    try {
                        val drivesResp = api.getSiteDrives(bearer(token), site.id)
                        if (!drivesResp.isSuccessful) continue
                        val drives = drivesResp.body()?.value ?: continue

                        Log.d(TAG, "  Site '${site.displayName}': ${drives.size} drives")

                        for (drive in drives) {
                            // Cada drive es una biblioteca de documentos — la representamos como carpeta compartida
                            val folderName = if (drive.name == "Documents" || drive.name == "Documentos")
                                site.displayName  // usar nombre del site si la library es genérica
                            else
                                "${site.displayName} — ${drive.name}"

                            sharedFolders.add(
                                FileItem(
                                    id       = "root",        // root del drive externo
                                    name     = folderName,
                                    isFolder = true,
                                    isShared = true,
                                    driveId  = drive.id
                                )
                            )
                            Log.d(TAG, "    + carpeta compartida: '$folderName' driveId=${drive.id}")
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "  Error en site ${site.id}: ${e.message}")
                    }
                }

                Result.Success(sharedFolders)
            } catch (e: Exception) {
                Log.e(TAG, "getSharedFoldersFromSites exc: ${e.message}")
                Result.Success(sharedFolders) // devolver lo que hayamos conseguido
            }
        }

    // ── Crear carpeta ─────────────────────────────────────────────

    suspend fun createFolder(token: String, parentId: String, name: String): Result<FileItem> =
        withContext(Dispatchers.IO) {
            try {
                val resp = api.createFolder(bearer(token), parentId, CreateFolderRequest(name = name.trim()))
                if (resp.isSuccessful) Result.Success(resp.body()!!.toFileItem())
                else Result.Error("Error ${resp.code()}")
            } catch (e: Exception) { Result.Error(e.message ?: "Error") }
        }

    // ── Subir archivo ─────────────────────────────────────────────

    suspend fun uploadFile(
        token: String, parentId: String, uri: Uri,
        customName: String? = null, onProgress: (Int) -> Unit = {}
    ): Result<FileItem> = withContext(Dispatchers.IO) {
        var tmp: File? = null
        try {
            val finalName = customName?.ifBlank { null } ?: getFileName(uri)
            tmp = File(context.cacheDir, "up_${System.currentTimeMillis()}")
            context.contentResolver.openInputStream(uri)?.use { i ->
                FileOutputStream(tmp).use { o -> i.copyTo(o) }
            } ?: return@withContext Result.Error("No se puede abrir el archivo")

            if (tmp.length() <= 4 * 1024 * 1024) {
                onProgress(10)
                val resp = api.uploadSmall(bearer(token), parentId, finalName,
                    tmp.asRequestBody(getMime(finalName).toMediaType()))
                onProgress(100)
                if (resp.isSuccessful) Result.Success(resp.body()!!.toFileItem())
                else Result.Error("Error ${resp.code()}")
            } else uploadLarge(token, parentId, finalName, tmp, onProgress)
        } catch (e: Exception) {
            Result.Error(e.message ?: "Error al subir")
        } finally { tmp?.delete() }
    }

    private suspend fun uploadLarge(
        token: String, parentId: String, name: String,
        file: File, onProgress: (Int) -> Unit
    ): Result<FileItem> {
        val sessionResp = api.createUploadSession(bearer(token), parentId, name, UploadSessionRequest())
        if (!sessionResp.isSuccessful) return Result.Error("No se pudo crear sesión de subida")
        val uploadUrl = sessionResp.body()!!.uploadUrl
        val fileSize = file.length(); val chunkSize = 5 * 1024 * 1024; var offset = 0L
        file.inputStream().use { stream ->
            while (offset < fileSize) {
                val len = minOf(chunkSize.toLong(), fileSize - offset).toInt()
                val chunk = ByteArray(len).also { stream.read(it) }
                val req = Request.Builder().url(uploadUrl)
                    .put(chunk.toRequestBody("application/octet-stream".toMediaType()))
                    .header("Content-Range", "bytes $offset-${offset + len - 1}/$fileSize").build()
                val resp = uploadClient.newCall(req).execute()
                if (!resp.isSuccessful && resp.code != 202)
                    return Result.Error("Error en fragmento: ${resp.code}")
                offset += len; onProgress(((offset.toFloat() / fileSize) * 100).toInt())
            }
        }
        return Result.Success(FileItem(id = "", name = name, isFolder = false, size = fileSize))
    }

    private fun getFileName(uri: Uri): String {
        var name = "file_${System.currentTimeMillis()}"
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && idx >= 0) name = c.getString(idx) ?: name
        }
        return name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
    }

    private fun getMime(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "gif" -> "image/gif"
        "mp4" -> "video/mp4"; "pdf" -> "application/pdf"
        else -> "application/octet-stream"
    }
}
