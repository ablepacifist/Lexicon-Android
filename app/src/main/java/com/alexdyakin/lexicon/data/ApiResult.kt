package com.alexdyakin.lexicon.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Every repository call returns one of these rather than throwing.
 *
 * The important case is [Unauthorized]: previously an expired or rotated token just
 * produced a per-screen failure with no way to react, so the app sat there signed out
 * without knowing it.
 */
sealed interface ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>
    data class Failure(val message: String, val code: Int? = null) : ApiResult<Nothing>
    data object Unauthorized : ApiResult<Nothing>

    val successOrNull: T? get() = (this as? Success)?.data
}

suspend inline fun <T> safeApiCall(crossinline block: suspend () -> T): ApiResult<T> = try {
    ApiResult.Success(block())
} catch (e: CancellationException) {
    // The caller's scope is going away (screen left). Swallowing this as a Failure kept
    // the coroutine running and writing an error into state nobody was watching.
    throw e
} catch (e: HttpException) {
    when (val code = e.code()) {
        401, 403 -> ApiResult.Unauthorized
        in 400..499 -> ApiResult.Failure(e.serverReason() ?: "The server refused that (HTTP $code).", code)
        else -> ApiResult.Failure("The server ran into a problem (HTTP $code). Try again in a minute.", code)
    }
} catch (e: SocketTimeoutException) {
    // Connected, but no answer in time: the request may still finish on the server, so
    // "can't reach the server" would send the user to check a connection that works.
    ApiResult.Failure("The server took too long to answer. Try again in a moment.")
} catch (e: IOException) {
    ApiResult.Failure("Can't reach the server. Check your connection.")
} catch (e: Exception) {
    // e.message is developer text (a serializer complaint, a null check); keep it in logcat.
    Log.w("Lexicon", "API call failed", e)
    ApiResult.Failure("Something went wrong. Please try again.")
}

/**
 * [safeApiCall] for what depends on something outside Lexicon, such as the National Weather Service or the light hub.
 * When that is down Lexicon answers 503 with a sentence for the player, which the shared handler would drop.
 */
suspend fun <T> explainedApiCall(block: suspend () -> T): ApiResult<T> {
    var serviceDownReason: String? = null
    val result = safeApiCall {
        try {
            block()
        } catch (e: HttpException) {
            if (e.code() == SERVICE_UNAVAILABLE) serviceDownReason = e.serverReason()
            throw e
        }
    }
    val reason = serviceDownReason
    return if (result is ApiResult.Failure && reason != null) ApiResult.Failure(reason, SERVICE_UNAVAILABLE) else result
}

private const val SERVICE_UNAVAILABLE = 503

/**
 * The reason a server gave for refusing a request, when it wrote one for the user: the
 * "error" or "message" field of a JSON body (Lexicon: "That torrent is already in your
 * torrent list"), or a short plain-text body (the game servers: "Too far away"). Never an HTML
 * error page. Callers read it for 4xx only; several 500 bodies carry exception text.
 * Retrofit buffers error bodies, so reading one here does no network I/O.
 */
@PublishedApi
internal fun HttpException.serverReason(): String? {
    val body = try {
        response()?.errorBody()?.string()?.trim()
    } catch (_: IOException) {
        null
    }
    if (body.isNullOrEmpty()) return null
    val reason = if (body.startsWith("{")) {
        val json = try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        listOf("error", "message").firstNotNullOfOrNull { key ->
            (json?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        }
    } else {
        body.takeUnless { it.startsWith("<") || it.startsWith("[") }
    }
    return reason?.takeIf { it.length <= MAX_REASON_LENGTH }
}

/** Longer than any message the servers write for the user; anything past it is not one. */
@PublishedApi
internal const val MAX_REASON_LENGTH = 300
