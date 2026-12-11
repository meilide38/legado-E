package io.legado.app.web

import android.graphics.Bitmap
import fi.iki.elonen.NanoHTTPD
import io.legado.app.api.ReturnData
import io.legado.app.api.controller.BookController
import io.legado.app.api.controller.BookSourceController
import io.legado.app.api.controller.ReplaceRuleController
import io.legado.app.api.controller.RssSourceController
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.AppWebDav
import io.legado.app.help.config.LocalConfig
import java.io.File
import java.security.MessageDigest
import io.legado.app.service.WebService
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.stackTraceStr
import io.legado.app.web.utils.AssetsWeb
import kotlinx.coroutines.runBlocking
import okio.Pipe
import okio.buffer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class HttpServer(port: Int) : NanoHTTPD(port) {
    private val assetsWeb = AssetsWeb("web")

    override fun serve(session: IHTTPSession): Response {
        WebService.serve()
        var returnData: ReturnData? = null
        val ct = ContentType(session.headers["content-type"]).tryUTF8()
        session.headers["content-type"] = ct.contentTypeHeader
        var uri = session.uri

        val startAt = System.currentTimeMillis()
        LogUtils.d(TAG) {
            "${session.method.name} - $uri - ${session.queryParameterString} - Start($startAt)"
        }

        try {
            if (uri.startsWith("/diary/")) return handleDiaryRequest(session)
            when (session.method) {
                Method.OPTIONS -> {
                    val response = newFixedLengthResponse("")
                    response.addHeader("Access-Control-Allow-Methods", "POST")
                    response.addHeader("Access-Control-Allow-Headers", "content-type")
                    response.addHeader("Access-Control-Allow-Origin", session.headers["origin"])
                    //response.addHeader("Access-Control-Max-Age", "3600");
                    return response
                }

                Method.POST -> {
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    val postData = files["postData"]

                    returnData = runBlocking {
                        when (uri) {
                            "/saveBookSource" -> BookSourceController.saveSource(postData)
                            "/saveBookSources" -> BookSourceController.saveSources(postData)
                            "/deleteBookSources" -> BookSourceController.deleteSources(postData)
                            "/saveBook" -> BookController.saveBook(postData)
                            "/deleteBook" -> BookController.deleteBook(postData)
                            "/saveBookProgress" -> BookController.saveBookProgress(postData)
                            "/addLocalBook" -> BookController.addLocalBook(session.parameters, files)
                            "/saveReadConfig" -> BookController.saveWebReadConfig(postData)
                            "/saveRssSource" -> RssSourceController.saveSource(postData)
                            "/saveRssSources" -> RssSourceController.saveSources(postData)
                            "/deleteRssSources" -> RssSourceController.deleteSources(postData)
                            "/saveReplaceRule" -> ReplaceRuleController.saveRule(postData)
                            "/deleteReplaceRule" -> ReplaceRuleController.delete(postData)
                            "/testReplaceRule" -> ReplaceRuleController.testRule(postData)
                            else -> null
                        }
                    }
                }

                Method.GET -> {
                    val parameters = session.parameters

                    returnData = when (uri) {
                        "/getBookSource" -> BookSourceController.getSource(parameters)
                        "/getBookSources" -> BookSourceController.sources
                        "/getBookshelf" -> BookController.bookshelf
                        "/getChapterList" -> BookController.getChapterList(parameters)
                        "/refreshToc" -> BookController.refreshToc(parameters)
                        "/getBookContent" -> BookController.getBookContent(parameters)
                        "/cover" -> BookController.getCover(parameters)
                        "/image" -> BookController.getImg(parameters)
                        "/getReadConfig" -> BookController.getWebReadConfig()
                        "/getRssSource" -> RssSourceController.getSource(parameters)
                        "/getRssSources" -> RssSourceController.sources
                        "/getReplaceRules" -> ReplaceRuleController.allRules
                        else -> null
                    }
                }

                else -> Unit
            }

            if (returnData == null) {
                if (uri.endsWith("/"))
                    uri += "index.html"
                return assetsWeb.getResponse(uri)
            }

            val response = if (returnData.data is Bitmap) {
                val outputStream = ByteArrayOutputStream()
                (returnData.data as Bitmap).compress(Bitmap.CompressFormat.PNG, 100, outputStream)
                val byteArray = outputStream.toByteArray()
                outputStream.close()
                val inputStream = ByteArrayInputStream(byteArray)
                newFixedLengthResponse(
                    Response.Status.OK,
                    "image/png",
                    inputStream,
                    byteArray.size.toLong()
                )
            } else {
                val data = returnData.data
                if (data is List<*> && data.size > 3000) {
                    val pipe = Pipe(16 * 1024)
                    Coroutine.async {
                        pipe.sink.buffer().outputStream().bufferedWriter(Charsets.UTF_8).use {
                            GSON.toJson(returnData, it)
                        }
                    }
                    newChunkedResponse(
                        Response.Status.OK,
                        "application/json",
                        pipe.source.buffer().inputStream()
                    )
                } else {
                    newFixedLengthResponse(GSON.toJson(returnData))
                }
            }
            response.addHeader("Access-Control-Allow-Methods", "GET, POST")
            response.addHeader("Access-Control-Allow-Origin", session.headers["origin"])
            LogUtils.d(TAG) {
                "${session.method.name} - $uri - ${session.queryParameterString} - End($startAt)"
            }
            return response
        } catch (e: Exception) {
            LogUtils.d(TAG) {
                "${session.method.name} - $uri - ${session.queryParameterString} - Error End($startAt)\n$e\n${e.stackTraceStr}"
            }
            return newFixedLengthResponse(e.message)
        }

    }



    /** Private diary endpoints require the app's local password. */
    private fun handleDiaryRequest(session: IHTTPSession): Response {
        fun respond(status: Response.IStatus, mime: String, body: String): Response =
            newFixedLengthResponse(status, mime, body).apply {
                addHeader("Access-Control-Allow-Origin", session.headers["origin"] ?: "*")
                addHeader("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS")
                addHeader("Access-Control-Allow-Headers", "content-type,x-legado-local-password")
                addHeader("Cache-Control", "no-store")
            }
        fun authorized(): Boolean {
            val expected = LocalConfig.password?.takeIf { it.isNotBlank() } ?: return false
            val supplied = session.headers["x-legado-local-password"] ?: return false
            return MessageDigest.isEqual(
                expected.toByteArray(Charsets.UTF_8),
                supplied.toByteArray(Charsets.UTF_8)
            )
        }
        if (session.method == Method.OPTIONS) return respond(Response.Status.OK, "text/plain", "")
        if (!authorized()) {
            return respond(Response.Status.UNAUTHORIZED, "application/json", """{"error":"需要正确的阅读器本地密码"}""")
        }
        return try {
            when {
                session.method == Method.GET && session.uri == "/diary/snapshot" -> {
                    val payload = runBlocking { AppWebDav.downloadDiarySnapshot() }
                        ?: return respond(Response.Status.NOT_FOUND, "application/json", """{"error":"云端暂无日记快照"}""")
                    respond(Response.Status.OK, "text/plain; charset=utf-8", payload)
                }
                session.method == Method.POST && session.uri == "/diary/snapshot" -> {
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    val payload = files["postData"] ?: throw IllegalArgumentException("日记快照内容为空")
                    runBlocking { AppWebDav.uploadDiarySnapshot(payload) }
                    respond(Response.Status.OK, "application/json", """{"ok":true}""")
                }
                session.method == Method.POST && session.uri == "/diary/attachment" -> {
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    val id = session.parameters["id"]?.firstOrNull()
                        ?: throw IllegalArgumentException("缺少附件 ID")
                    val tempPath = files["file"] ?: throw IllegalArgumentException("缺少附件文件")
                    val mime = session.parameters["mimeType"]?.firstOrNull() ?: "application/octet-stream"
                    runBlocking { AppWebDav.uploadDiaryAttachment(id, File(tempPath), mime) }
                    respond(Response.Status.OK, "application/json", """{"ok":true}""")
                }
                session.method == Method.GET && session.uri == "/diary/attachment" -> {
                    val id = session.parameters["id"]?.firstOrNull()
                        ?: throw IllegalArgumentException("缺少附件 ID")
                    val bytes = runBlocking { AppWebDav.downloadDiaryAttachment(id) }
                        ?: return respond(Response.Status.NOT_FOUND, "application/json", """{"error":"云端附件不存在"}""")
                    newFixedLengthResponse(
                        Response.Status.OK,
                        "application/octet-stream",
                        ByteArrayInputStream(bytes),
                        bytes.size.toLong()
                    ).apply {
                        addHeader("Access-Control-Allow-Origin", session.headers["origin"] ?: "*")
                        addHeader("Access-Control-Allow-Headers", "content-type,x-legado-local-password")
                        addHeader("Cache-Control", "no-store")
                    }
                }
                session.method == Method.DELETE && session.uri == "/diary/attachment" -> {
                    val id = session.parameters["id"]?.firstOrNull()
                        ?: throw IllegalArgumentException("缺少附件 ID")
                    runBlocking { AppWebDav.deleteDiaryAttachment(id) }
                    respond(Response.Status.OK, "application/json", """{"ok":true}""")
                }
                else -> respond(Response.Status.NOT_FOUND, "application/json", """{"error":"未知日记接口"}""")
            }
        } catch (error: Exception) {
            respond(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                GSON.toJson(mapOf("error" to (error.message ?: "日记同步失败")))
            )
        }
    }

    companion object {
        private const val TAG = "HttpServer"
    }

}
