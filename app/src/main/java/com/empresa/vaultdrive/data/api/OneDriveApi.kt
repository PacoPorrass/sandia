package com.empresa.vaultdrive.data.api

import com.empresa.vaultdrive.data.model.*
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.util.concurrent.TimeUnit

interface OneDriveApi {

    // ── Drive propio ───────────────────────────────────────────────

    @GET("v1.0/me/drive/items/{itemId}/children")
    suspend fun getChildren(
        @Header("Authorization") token: String,
        @Path("itemId") itemId: String,
        @Query("\$select") select: String = "id,name,folder,file,size,lastModifiedDateTime,@microsoft.graph.downloadUrl,remoteItem",
        @Query("\$top") top: Int = 200
    ): Response<DriveItemListResponse>

    // ── Drive externo (carpetas compartidas) ───────────────────────

    @GET("v1.0/drives/{driveId}/items/{itemId}/children")
    suspend fun getChildrenByDrive(
        @Header("Authorization") token: String,
        @Path("driveId") driveId: String,
        @Path("itemId") itemId: String,
        @Query("\$select") select: String = "id,name,folder,file,size,lastModifiedDateTime,@microsoft.graph.downloadUrl,remoteItem",
        @Query("\$top") top: Int = 200
    ): Response<DriveItemListResponse>

    // ── sharedWithMe (archivos/carpetas compartidos directamente) ──

    @GET("v1.0/me/drive/sharedWithMe")
    suspend fun getSharedWithMe(
        @Header("Authorization") token: String,
        @Query("\$top") top: Int = 200
    ): Response<DriveItemListResponse>

    @GET("v1.0/me/drive/sharedWithMe")
    suspend fun getSharedWithMeRaw(
        @Header("Authorization") token: String
    ): Response<ResponseBody>

    // ── Sites del tenant (SharePoint — donde están las carpetas compartidas por grupo) ──

    // Lista todos los sites del tenant
    @GET("v1.0/sites")
    suspend fun getSites(
        @Header("Authorization") token: String,
        @Query("search") search: String = "*",
        @Query("\$top") top: Int = 50
    ): Response<SiteListResponse>

    // Drive raíz de un site
    @GET("v1.0/sites/{siteId}/drive/root/children")
    suspend fun getSiteRootChildren(
        @Header("Authorization") token: String,
        @Path("siteId") siteId: String,
        @Query("\$select") select: String = "id,name,folder,file,size,lastModifiedDateTime,@microsoft.graph.downloadUrl",
        @Query("\$top") top: Int = 200
    ): Response<DriveItemListResponse>

    // Drives de un site (puede tener varios document libraries)
    @GET("v1.0/sites/{siteId}/drives")
    suspend fun getSiteDrives(
        @Header("Authorization") token: String,
        @Path("siteId") siteId: String
    ): Response<DriveListResponse>

    // Sites en los que el usuario es miembro (más preciso)
    @GET("v1.0/me/followedSites")
    suspend fun getFollowedSites(
        @Header("Authorization") token: String,
        @Query("\$top") top: Int = 50
    ): Response<SiteListResponse>

    // ── Upload ─────────────────────────────────────────────────────

    @POST("v1.0/me/drive/items/{parentId}/children")
    suspend fun createFolder(
        @Header("Authorization") token: String,
        @Path("parentId") parentId: String,
        @Body body: CreateFolderRequest
    ): Response<DriveItem>

    @PUT("v1.0/me/drive/items/{parentId}:/{fileName}:/content")
    suspend fun uploadSmall(
        @Header("Authorization") token: String,
        @Path("parentId") parentId: String,
        @Path("fileName", encoded = false) fileName: String,
        @Body content: RequestBody
    ): Response<DriveItem>

    @POST("v1.0/me/drive/items/{parentId}:/{fileName}:/createUploadSession")
    suspend fun createUploadSession(
        @Header("Authorization") token: String,
        @Path("parentId") parentId: String,
        @Path("fileName", encoded = false) fileName: String,
        @Body body: UploadSessionRequest
    ): Response<UploadSession>

    companion object {
        fun create(): OneDriveApi = Retrofit.Builder()
            .baseUrl("https://graph.microsoft.com/")
            .client(
                OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .writeTimeout(120, TimeUnit.SECONDS)
                    .build()
            )
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(OneDriveApi::class.java)
    }
}
