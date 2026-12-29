# Store distribution

## Google Play

The stable `.github/workflows/release.yml` pipeline builds and signs the `playstore` flavor App Bundle as `QuantumMPV-playstore-vX.Y.Z.aab`, with the same release certificate as the APKs. It has application ID `com.quantummpv.app` and leaves out what Play does not allow: self-update, `REQUEST_INSTALL_PACKAGES`, `MANAGE_EXTERNAL_STORAGE`, yt-dlp, torrents and donation or payment links. It uses the FongMi native libraries. The Standard, FongMi, No-Vulkan and F-Droid-style APKs are for direct distribution only.

The App Bundle build has to run without ABI APK splits (see [issue 402800800](https://issuetracker.google.com/402800800)). For a local unsigned bundle, use `./gradlew -PbundleWithoutAbiSplits=true bundlePlaystoreRelease`; build APKs separately without that property. Release CI checks the AAB package ID, version name/code, forbidden permissions, all four native ABIs, and native library bytes against the pinned FongMi AAR before signing.

Play Console still needs, from the owner: the Data safety form, a privacy policy URL, declarations for the remaining sensitive permissions (for example `SYSTEM_ALERT_WINDOW` and `RECORD_AUDIO`), and a review of the online features (lyrics, subtitle and cover-art lookups) against current store policy.

One-time setup:

1. Create the Play Console app with package name `com.quantummpv.app`. Complete the initial app setup and make the first manual upload if Play Console requires it.
2. Enable the Google Play Android Developer API in the Google Cloud project.
3. Configure Workload Identity Federation for GitHub Actions. Restrict the provider's attribute condition to this repository and the `play-store` GitHub environment. Do not create a downloadable service-account JSON key.
4. Give the Google service account only the Play Console app permissions needed to manage releases for this app. Add it under Play Console API access.
5. Create a GitHub environment named `play-store`, restrict deployments to the default branch, and add required reviewers. Add these environment variables:
   - `PLAY_WIF_PROVIDER`: the full Workload Identity Provider resource name.
   - `PLAY_SERVICE_ACCOUNT`: the service-account email address.
6. Publish the GitHub release, then run **Actions → Publish to Google Play** with that tag. Internal, alpha and beta tracks are completed automatically after the environment approval. Production is uploaded as a draft and must be reviewed and published manually in Play Console.

The release's `production` environment still protects the private signing key. The Play upload workflow receives only the public AAB downloaded from the published GitHub release and short-lived OIDC credentials.

### Narrow Workload Identity Federation trust

Configure the OIDC provider to map:

```
google.subject=assertion.sub
attribute.repository=assertion.repository
attribute.ref=assertion.ref
attribute.environment=assertion.environment
```

Restrict the provider condition to
`assertion.repository == 'SimplyFahimOfficial/QuantumMPV'`,
`assertion.ref == 'refs/heads/master'`, and
`assertion.environment == 'play-store'`. Grant `roles/iam.workloadIdentityUser` to the
Google service account for a `principalSet` restricted to this repository. The
`PLAY_WIF_PROVIDER` variable is the full resource name:
`projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/providers/PROVIDER_ID`.
Do not grant project-owner permissions.

### App signing compatibility

Google Play App Signing uses the app-signing key for APKs delivered to users; the key that signs
the uploaded AAB is the upload key. When enrolling, preserve QuantumMPV's existing release
certificate as the Play app-signing key if users who installed APKs from GitHub must be able to
update through Play. Configure the accepted upload certificate in Play Console and verify the
first release using internal testing before production.
Before the first upload, verify in Play Console **App integrity** that the **App signing key certificate SHA-256** matches `RELEASE_SIGNING_CERT_SHA256`. The upload-key fingerprint alone is not sufficient. If the app-signing fingerprint differs, stop: GitHub-installed users may not be able to update through Play.

## F-Droid status

The `fdroid` flavor (`./gradlew :app:assembleFdroidRelease`, application ID `com.quantummpv.app`) has no Google Cast or Play services, no self-update, no yt-dlp or torrent code or binaries, and otherwise only open-source Gradle dependencies. GitHub releases attach it as `QuantumMPV-fdroid-vX.Y.Z.apk`, signed with the QuantumMPV release key.

It is **not** ready for the official F-Droid catalogue. F-Droid builds every native dependency from source, while this build still consumes the prebuilt `mpvlib.aar` (mpv and FFmpeg) that `tools/verify_native_artifacts.py` downloads, and prebuilt native libraries from Maven packages. A submission needs a source-build recipe for those, a licence audit, a tested `fdroiddata` metadata entry and F-Droid maintainer review. GitHub Actions cannot publish to the official catalogue.
