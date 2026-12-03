# Verse Cards forced-alignment API v1

The API aligns the original lyric lines to a whole song and returns timestamps relative to the start of the audio. The Android client uses the HTTPS base URL configured by `versecards.alignUrl` and sends audio only after the user confirms the upload. An empty base URL disables alignment. Debug builds allow local testing on `localhost` and `10.0.2.2`.

Send `User-Agent` on each request. A deployment may require the revocable shared `X-VerseCards-Key` header on every endpoint. The examples use `ALIGN_URL` for the base URL and `ALIGN_KEY` for the shared key. Omit the key header if the deployment does not require one.

## Submit a job

`POST /v1/alignments` takes a `multipart/form-data` body with these parts.

| Part | Content type | Required | Value |
| --- | --- | --- | --- |
| `audio` | `audio/*` or `application/octet-stream` | Yes | The whole song as a file part with its filename. The file limit is 50 MB (50,000,000 bytes). Use `application/octet-stream` if the extension does not identify the type. |
| `lines` | `application/json` | Yes | A UTF-8 object such as `{"lines":["Привіт","Світ"]}`. Supply at least one non-empty lyric line in song order and omit section labels. |
| `stanzaBreaks` | `application/json` | No | An array of zero-based indices of the lines after which a stanza ends, such as `[0]`. Defaults to no stanza breaks. |
| `language` | `text/plain` | No | An ISO 639-1 language code such as `uk`, or `auto` (default). The server must support English and Ukrainian alignment. |
| `granularity` | `text/plain` | No | `line` (default) or `word`. Android requests `line`. |

```sh
curl --fail-with-body "$ALIGN_URL/v1/alignments" \
  -A 'VerseCards/1.2.0 (+https://www.tiktok.com/@l0k1.music)' \
  -H "X-VerseCards-Key: $ALIGN_KEY" \
  -F 'audio=@song.wav;type=audio/wav' \
  -F 'lines={"lines":["Привіт","Світ"]};type=application/json' \
  -F 'stanzaBreaks=[0];type=application/json' \
  -F 'language=uk' \
  -F 'granularity=line'
```

The server returns HTTP `202` with a job ID and status. `pollAfterMs` is an optional delay in milliseconds.

```json
{"jobId":"abc123","status":"queued","pollAfterMs":2000}
```

## Read job status and results

`GET /v1/alignments/{jobId}` returns HTTP `200` while the job exists. Use the `jobId` returned by the POST as one URL path segment.

```sh
curl --fail-with-body "$ALIGN_URL/v1/alignments/$JOB_ID" \
  -A 'VerseCards/1.2.0 (+https://www.tiktok.com/@l0k1.music)' \
  -H "X-VerseCards-Key: $ALIGN_KEY"
```

The possible statuses are `queued`, `running`, `done`, and `failed`. The server can include `progress` (a fraction from 0 to 1) and `pollAfterMs` (a nonnegative integer in milliseconds). Android waits 2 seconds before the first poll when the POST omits that delay. For later polls, Android uses the server delay if given. Otherwise it multiplies the previous wait by 1.5, up to 10 seconds.

```json
{"status":"running","progress":0.35,"pollAfterMs":3000}
```

A `done` response includes a `result` with exactly one entry for every submitted line, with each zero-based `index` occurring once. `startMs` and `endMs` are integer milliseconds from the start of the audio and can be `null` for unaligned lines. `confidence` is a number from 0 to 1. `language` and `audioDurationMs` can be `null`. `model` identifies the aligner, and `lrc` is synced lyric text with `[mm:ss.xx]` timestamps and the original text of timed lines.

```json
{
  "status": "done",
  "result": {
    "language": "uk",
    "audioDurationMs": 2500,
    "model": "mms-fa",
    "lrc": "[00:00.35]Привіт",
    "lines": [
      {"index": 0, "startMs": 350, "endMs": 900, "confidence": 0.9},
      {"index": 1, "startMs": null, "endMs": null, "confidence": 0.0}
    ]
  }
}
```

A job that fails after acceptance includes an `error` object in its HTTP `200` status response.

```json
{"status":"failed","error":{"code":"no_vocals","message":"No vocals found"}}
```

## Cancel a job

`DELETE /v1/alignments/{jobId}` cancels a queued or running job, removes its data, and returns HTTP `204` with an empty body. Android sends a best-effort DELETE for a known job when the caller cancels or when 10 minutes have elapsed since starting the POST.

```sh
curl --fail-with-body -X DELETE "$ALIGN_URL/v1/alignments/$JOB_ID" \
  -A 'VerseCards/1.2.0 (+https://www.tiktok.com/@l0k1.music)' \
  -H "X-VerseCards-Key: $ALIGN_KEY"
```

## HTTP errors

The response body is JSON with an `error` object, for example `{"error":{"code":"lyrics_mismatch","message":"Too few lines could be aligned"}}`.

| HTTP status | Error code | Meaning |
| --- | --- | --- |
| `400` | `bad_request` | Invalid request fields or audio duration above the server limit. |
| `401` | | A configured shared key is missing or invalid. |
| `404` | `job_not_found` | The job is unknown or expired. |
| `413` | `payload_too_large` | The upload exceeds the server limit. |
| `415` | `unsupported_media` | The server cannot decode the audio format. |
| `422` | `lyrics_mismatch` or `no_vocals` | The lyrics could not be aligned or no vocals were detected. |
| `429` | `rate_limited` | The request exceeds the rate limit. Include `Retry-After`. |
| `503` | `busy` | The server cannot accept work. Include `Retry-After`. |

Android surfaces `429` and `503` without retrying. `Retry-After` can contain a delay in seconds or an HTTP date.

## Retention

Delete uploaded audio, submitted lyrics, and intermediate media when a job completes, fails, or is cancelled. Enforce a maximum retention of one hour, including cleanup of abandoned jobs and expiry of lyric-bearing results. Do not log lyric text or uploaded filenames. Operational logs may include the job ID, duration, line count, and processing timings.
