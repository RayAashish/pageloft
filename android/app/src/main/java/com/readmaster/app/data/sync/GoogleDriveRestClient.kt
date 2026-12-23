package com.readmaster.app.data.sync

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class DriveRemoteFile(
    val id: String,
    val name: String,
    val size: Long,
    val modifiedTime: String
)

class DriveUnauthorizedException(message: String) : Exception(message)

/**
 * Lightweight OkHttp Google Drive REST v3 client targeting `spaces=appDataFolder`.
 */
object GoogleDriveRestClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    private const val BASE_FILES = "https://www.googleapis.com/drive/v3/files"
    private const val UPLOAD_FILES = "https://www.googleapis.com/upload/drive/v3/files"

    fun listAppDataFiles(accessToken: String): List<DriveRemoteFile> {
        val all = mutableListOf<DriveRemoteFile>()
        var pageToken: String? = null
        do {
            val tokenParam = if (!pageToken.isNullOrBlank()) {
                "&pageToken=" + URLEncoder.encode(pageToken, "UTF-8")
            } else ""
            val url = "$BASE_FILES?spaces=appDataFolder&fields=nextPageToken,files(id,name,size,modifiedTime)&pageSize=500$tokenParam"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) throw DriveUnauthorizedException("Access token expired")
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    throw IllegalStateException("Drive list failed (${resp.code}): $err")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val arr: JSONArray = json.optJSONArray("files") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    all.add(
                        DriveRemoteFile(
                            id = obj.optString("id"),
                            name = obj.optString("name"),
                            size = obj.optString("size", "0").toLongOrNull() ?: 0L,
                            modifiedTime = obj.optString("modifiedTime", "")
                        )
                    )
                }
                pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
            }
        } while (pageToken != null)
        return all
    }

    fun downloadBytes(accessToken: String, fileId: String): ByteArray {
        val req = Request.Builder()
            .url("$BASE_FILES/$fileId?alt=media")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw DriveUnauthorizedException("Access token expired")
            if (!resp.isSuccessful) {
                throw IllegalStateException("Drive download failed (${resp.code})")
            }
            return resp.body?.bytes() ?: ByteArray(0)
        }
    }

    fun downloadToFile(accessToken: String, fileId: String, destFile: File): Boolean {
        destFile.parentFile?.mkdirs()
        val temp = File(destFile.parentFile, "${destFile.name}.part")
        val req = Request.Builder()
            .url("$BASE_FILES/$fileId?alt=media")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw DriveUnauthorizedException("Access token expired")
            if (!resp.isSuccessful) {
                throw IllegalStateException("Drive download failed (${resp.code})")
            }
            val bodyStream = resp.body?.byteStream() ?: return false
            FileOutputStream(temp).use { out ->
                bodyStream.copyTo(out)
            }
        }
        if (temp.length() > 0L) {
            if (destFile.exists()) destFile.delete()
            return temp.renameTo(destFile)
        }
        temp.delete()
        return false
    }

    fun uploadBytes(
        accessToken: String,
        existingFileId: String?,
        fileName: String,
        mimeType: String,
        data: ByteArray
    ): String {
        val metaJson = JSONObject().apply {
            put("name", fileName)
            if (existingFileId == null) {
                put("parents", JSONArray().put("appDataFolder"))
            }
        }.toString()

        val body = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metaJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addPart(data.toRequestBody(mimeType.toMediaType()))
            .build()

        val builder = Request.Builder().header("Authorization", "Bearer $accessToken")
        val req = if (existingFileId != null) {
            builder.url("$UPLOAD_FILES/$existingFileId?uploadType=multipart").patch(body).build()
        } else {
            builder.url("$UPLOAD_FILES?uploadType=multipart").post(body).build()
        }

        client.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw DriveUnauthorizedException("Access token expired")
            if (!resp.isSuccessful) {
                val err = resp.body?.string().orEmpty()
                throw IllegalStateException("Drive upload failed (${resp.code}): $err")
            }
            val obj = JSONObject(resp.body?.string().orEmpty())
            return obj.optString("id")
        }
    }

    fun uploadFile(
        accessToken: String,
        existingFileId: String?,
        remoteName: String,
        mimeType: String,
        localFile: File
    ): String {
        val metaJson = JSONObject().apply {
            put("name", remoteName)
            if (existingFileId == null) {
                put("parents", JSONArray().put("appDataFolder"))
            }
        }.toString()

        val body = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metaJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addPart(localFile.asRequestBody(mimeType.toMediaType()))
            .build()

        val builder = Request.Builder().header("Authorization", "Bearer $accessToken")
        val req = if (existingFileId != null) {
            builder.url("$UPLOAD_FILES/$existingFileId?uploadType=multipart").patch(body).build()
        } else {
            builder.url("$UPLOAD_FILES?uploadType=multipart").post(body).build()
        }

        client.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw DriveUnauthorizedException("Access token expired")
            if (!resp.isSuccessful) {
                val err = resp.body?.string().orEmpty()
                throw IllegalStateException("Drive file upload failed (${resp.code}): $err")
            }
            val obj = JSONObject(resp.body?.string().orEmpty())
            return obj.optString("id")
        }
    }
}
