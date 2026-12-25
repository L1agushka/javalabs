package ru.nstu.labs.client.remote

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.runBlocking

class KtorTransport(connectTimeout: Duration, requestTimeout: Duration) : AutoCloseable {
    data class Response(val status: Int, val bytes: ByteArray)

    private val client = HttpClient(CIO) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = connectTimeout.toMillis()
            requestTimeoutMillis = requestTimeout.toMillis()
        }
    }

    @Throws(IOException::class, InterruptedException::class)
    fun exchange(verb: String, address: String, payload: ByteArray?, mediaType: String?): Response = runBlocking {
        val reply = client.request(address) {
            method = HttpMethod.parse(verb)
            accept(ContentType.Application.Json)
            accept(ContentType.parse("application/problem+json"))
            accept(ContentType.Application.OctetStream)
            if (mediaType != null) contentType(ContentType.parse(mediaType))
            if (payload != null) setBody(payload)
        }
        Response(reply.status.value, reply.body<ByteArray>())
    }

    override fun close() = client.close()
}
