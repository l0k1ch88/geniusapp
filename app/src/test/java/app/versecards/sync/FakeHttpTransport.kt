package app.versecards.sync

class FakeHttpTransport : HttpTransport {
    val requests = mutableListOf<HttpRequest>()
    private val responses = ArrayDeque<suspend () -> HttpResponse>()

    fun enqueue(response: suspend () -> HttpResponse) {
        responses.addLast(response)
    }

    fun respond(code: Int, body: String = "", headers: Map<String, List<String>> = emptyMap()) {
        enqueue { HttpResponse(code, headers, body.encodeToByteArray()) }
    }

    override suspend fun execute(request: HttpRequest, maxBodyBytes: Long): HttpResponse {
        requests.add(request)
        val response = responses.removeFirstOrNull() ?: error("Unexpected HTTP request to ${request.url}")
        return response().also {
            if (it.body.size > maxBodyBytes) throw HttpBodyTooLargeException(maxBodyBytes)
        }
    }
}
