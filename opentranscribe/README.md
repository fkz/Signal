# OpenTranscribe v1 (draft)

Standalone Android library for client and provider apps. No engine, UI, network permission or automatic provider selection.

## Build and consume

With Gradle 8.11.1, JDK 17 or 21, Android SDK 35 and Build Tools 34.0.0, run
`gradle assembleRelease testReleaseUnitTest` here. Copy
`build/outputs/aar/opentranscribe-release.aar` into each app's libs directory
and add `implementation(files("libs/opentranscribe-release.aar"))` to its
Kotlin Gradle dependencies. Local AARs have no dependency metadata.
Use Kotlin 2.1.21 and add
`implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")`.
 The AAR contains the generated Binder classes and
the package visibility query. Consumers need no AIDL compiler. Minimum API 26.

## Provider

Register an Android Service in the provider app.

```xml
<service android:name=".TranscriptionService" android:exported="true">
    <intent-filter>
        <action android:name="org.opentranscribe.action.TRANSCRIPTION_SERVICE" />
    </intent-filter>
</service>
```

Return an ITranscriptionService.Stub from onBind for this action. Return
OpenTranscribe.VERSION from getProtocolVersion(). Keep getProviderInfo() fast
and independent of model loading. Return localized names, a list of profiles
with stable provider-local IDs, and optionally the fully qualified class name
of an exported settings Activity in the same package. Only launch it explicitly
after user interaction. Use -1 for unknown model size, bytes otherwise.
Uninstalled profiles are visible for setup but cannot accept requests.

## Client

Use org.opentranscribe.v1.*. List OpenTranscribe.discover(packageManager)
using Android app labels and package names. Persist the chosen ComponentName,
verified signing identity and profile ID. Recheck identity before binding.
Require a new choice if the provider disappears or identity changes. Never
silently send data to a different provider. Selection and trust checks belong
to the app. A provider can retain audio or misrepresent offline processing.

```kotlin
val bound = context.bindService(
    OpenTranscribe.bindIntent(selected), connection, Context.BIND_AUTO_CREATE
)
```

Handle bind failure and SecurityException. In onServiceConnected obtain
`val service = ITranscriptionService.Stub.asInterface(binder)`. Query the
version and providerInfo on a worker thread for the profile picker. In a
lifecycle-bound coroutine use either of the following alternatives.

```kotlin
val options = TranscriptionOptions(
    profile = profileId,
    mimeType = "audio/ogg",
    timestamps = Timestamps.SEGMENT
)
val text = service.transcribeText(options) { openAudio() }
```

For live updates, enable partial results only if advertised.

```kotlin
service.transcribe(options.copy(partialResults = true)) { openAudio() }
    .collect { event ->
        when (event) {
            is TranscriptionEvent.Progress -> showProgress(event.percent)
            is TranscriptionEvent.PartialResult -> preview(event.text)
            is TranscriptionEvent.Segment -> appendSegment(event.value)
            is TranscriptionEvent.Error -> showError(event.code)
            TranscriptionEvent.Complete -> finishTranscript()
        }
    }
```

Each collection starts a new job. Supply a fresh read-only ParcelFileDescriptor
from openAudio. The adapter checks version and profile before opening audio,
runs Binder calls on Dispatchers.IO and closes the local descriptor after
dispatch. Use a remote service. For local calls use raw AIDL with an explicitly
duplicated descriptor. Cancel the collecting coroutine to cancel an active job.
The text helper throws TranscriptionException for provider errors. Both APIs
propagate setup and transport exceptions. A slow collector can exhaust the
event buffer, which fails the flow instead of silently losing segments.

Stream encoded audio via a pipe on a separate worker, closing the writer at
EOF. Never assume seekability. Keep the binding until terminal callback or
failure, handle RemoteException, disconnect and timeout, then unbind and
close outstanding resources. Route callbacks from Binder threads to the UI.

## Wire rules

* Use exact MIME types without parameters and BCP 47 language tags. Empty
  language requests detection, empty translateTo disables translation.
  Null capability arrays mean no support. Explicitly advertise NONE (0),
  SEGMENT (1) and/or WORD (2). Never downgrade a requested option silently.
  Offline is the default. Require user consent before permitting network use.
* Treat incoming data as untrusted. Check caller authorization and capture
  Binder.getCallingUid() before dispatching to a worker. Scope jobs and
  cancellation by UID and unique requestId. Limit concurrent jobs and audio
  length. Validate the request against the current profile before reading.
  Close the received descriptor on all paths, including rejection, callback
  death and cancellation. Do not log audio or transcripts.
* Serialize callbacks per job. Optional progress is 0–100. Partial text
  replaces the pending preview. Each onSegment clears the preview and appends
  committed text verbatim, including necessary whitespace. For NONE use -1
  for both times. Otherwise use half-open millisecond intervals relative to
  audio start. Only WORD includes timed words. Language and speaker labels
  may be absent. Keep each Binder transaction below 64 KiB, splitting long
  transcripts across segments and throttling callbacks.
* End once with onComplete (including silence) or onError with an
  OpenTranscribe error constant. cancel is idempotent and produces CANCELLED
  if the job is still active. Ignore late callbacks after termination.
* Keep the v1 transaction order and field order stable. Incompatible versions
  require a new interface namespace and discovery action.
