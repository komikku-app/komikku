package eu.kanade.tachiyomi.data.track.yamtrack

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException

class YamtrackApiException(val code: Int, message: String) : IOException(message) {

    /** The server answers 404 to every API path while its `API_ENABLED` setting is off. */
    val isApiDisabled: Boolean
        get() = message == API_DISABLED_DETAIL

    companion object {
        private const val API_DISABLED_DETAIL = "The API is disabled."

        /**
         * Error bodies are `{"detail": "..."}`, and validation errors add
         * `"errors": {"field": ["message"]}`, which is the more useful part.
         */
        fun from(code: Int, body: String): YamtrackApiException {
            val message = runCatching {
                val json = Json.parseToJsonElement(body).jsonObject
                json["errors"]?.jsonObject?.entries
                    ?.joinToString("\n") { (field, messages) ->
                        "$field: " + messages.jsonArray.joinToString(" ") { it.jsonPrimitive.content }
                    }
                    ?: json["detail"]?.jsonPrimitive?.content
            }.getOrNull()
            return YamtrackApiException(code, message ?: "HTTP error $code")
        }
    }
}
