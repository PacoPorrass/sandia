package com.empresa.vaultdrive.data.model

import com.google.gson.annotations.SerializedName

data class DriveItemListResponse(
    @SerializedName("value") val value: List<DriveItem> = emptyList()
)

data class DriveItem(
    @SerializedName("id")                           val id: String = "",
    @SerializedName("name")                         val name: String = "",
    @SerializedName("folder")                       val folder: FolderFacet? = null,
    @SerializedName("file")                         val file: FileFacet? = null,
    @SerializedName("size")                         val size: Long? = null,
    @SerializedName("lastModifiedDateTime")         val lastModifiedDateTime: String? = null,
    @SerializedName("@microsoft.graph.downloadUrl") val downloadUrl: String? = null,
    @SerializedName("remoteItem")                   val remoteItem: RemoteItem? = null
)

data class FolderFacet(
    @SerializedName("childCount") val childCount: Int = 0
)

data class FileFacet(
    @SerializedName("mimeType") val mimeType: String? = null
)

data class RemoteItem(
    @SerializedName("id")                           val id: String? = null,
    @SerializedName("name")                         val name: String? = null,
    @SerializedName("folder")                       val folder: FolderFacet? = null,
    @SerializedName("file")                         val file: FileFacet? = null,
    @SerializedName("size")                         val size: Long? = null,
    @SerializedName("lastModifiedDateTime")         val lastModifiedDateTime: String? = null,
    @SerializedName("fileSystemInfo")               val fileSystemInfo: FileSystemInfo? = null,
    @SerializedName("parentReference")              val parentReference: ParentRef? = null
)

data class FileSystemInfo(
    @SerializedName("lastModifiedDateTime") val lastModifiedDateTime: String? = null
)

data class ParentRef(
    @SerializedName("driveId") val driveId: String? = null,
    @SerializedName("driveType") val driveType: String? = null,
    @SerializedName("id")      val id: String? = null,
    @SerializedName("path")    val path: String? = null
)

data class CreateFolderRequest(
    @SerializedName("name")                              val name: String,
    @SerializedName("folder")                            val folder: FolderFacet = FolderFacet(),
    @SerializedName("@microsoft.graph.conflictBehavior") val conflictBehavior: String = "fail"
)

data class UploadSessionRequest(
    @SerializedName("item") val item: UploadItemProps = UploadItemProps()
)
data class UploadItemProps(
    @SerializedName("@microsoft.graph.conflictBehavior") val conflictBehavior: String = "replace"
)
data class UploadSession(
    @SerializedName("uploadUrl") val uploadUrl: String = ""
)

// ── FileItem UI model ──────────────────────────────────────────────

data class FileItem(
    val id: String,
    val name: String,
    val isFolder: Boolean,
    val size: Long = 0L,
    val lastModified: String = "",
    val mimeType: String? = null,
    val downloadUrl: String? = null,
    val childCount: Int = 0,
    val isShared: Boolean = false,
    val driveId: String? = null
)

fun DriveItem.toFileItem(): FileItem {
    val r = remoteItem
    return if (r != null) {
        // CARPETA COMPARTIDA:
        // - id navegable = remoteItem.id  (NO el wrapper id)
        // - driveId = remoteItem.parentReference.driveId
        // - es carpeta si remoteItem.folder != null O si remoteItem.file == null
        //   (algunos tenants no incluyen folder facet pero tampoco file facet)
        val isDir = r.folder != null || (r.file == null && folder == null && file == null)
        FileItem(
            id           = r.id?.takeIf { it.isNotBlank() } ?: id,
            name         = name.ifBlank { r.name ?: id },
            isFolder     = isDir,
            size         = r.size ?: size ?: 0L,
            lastModified = r.lastModifiedDateTime
                ?: r.fileSystemInfo?.lastModifiedDateTime
                ?: lastModifiedDateTime ?: "",
            mimeType     = r.file?.mimeType ?: file?.mimeType,
            downloadUrl  = downloadUrl,
            childCount   = r.folder?.childCount ?: folder?.childCount ?: 0,
            isShared     = true,
            driveId      = r.parentReference?.driveId
        )
    } else {
        FileItem(
            id           = id,
            name         = name,
            isFolder     = folder != null,
            size         = size ?: 0L,
            lastModified = lastModifiedDateTime ?: "",
            mimeType     = file?.mimeType,
            downloadUrl  = downloadUrl,
            childCount   = folder?.childCount ?: 0,
            isShared     = false,
            driveId      = null
        )
    }
}

sealed class Result<out T> {
    data class Success<T>(val data: T) : Result<T>()
    data class Error(val message: String) : Result<Nothing>()
}

// ── Modelos para Sites/SharePoint ─────────────────────────────────

data class SiteListResponse(
    @SerializedName("value") val value: List<SiteItem> = emptyList()
)

data class SiteItem(
    @SerializedName("id")          val id: String = "",
    @SerializedName("name")        val name: String = "",
    @SerializedName("displayName") val displayName: String = "",
    @SerializedName("webUrl")      val webUrl: String = ""
)

data class DriveListResponse(
    @SerializedName("value") val value: List<DriveInfo> = emptyList()
)

data class DriveInfo(
    @SerializedName("id")   val id: String = "",
    @SerializedName("name") val name: String = "",
    @SerializedName("driveType") val driveType: String = ""
)
