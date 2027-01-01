# Publishing Haus Media with Fastlane

The Android workflow runs credential-free checks on pull requests and pushes to main. Play uploads and promotions use manual dispatch on main and short-lived Google credentials. The workflow does not update screenshots, store text, privacy URLs or app content declarations. Complete those in Play Console.

## First upload

Open the existing Haus Media app in Play Console. Choose internal testing, create a release and enroll in Play App Signing with a Google-generated distribution key. Upload the signed HausMedia-1.0.0.aab from dist/Google-Play-1.0.0 (com.keiferstone.hausmedia, code 7). Check the package and signing information before confirming. Complete required declarations, add testers and roll out to internal testing. A draft is insufficient for promotion. See [Fastlane setup](https://docs.fastlane.tools/actions/upload_to_play_store/) and [Play API access](https://developers.google.com/android-publisher/getting_started).

## GitHub protections before credentials

In repository Settings → Environments, create play-internal and play-production. For each choose Selected branches and tags and add a **branch** rule for main only. Require keiferstone as a production reviewer, allow self-review for a solo maintainer and turn off administrator bypass. Save and verify. Review any changes to workflows or release code before merging. Do not store publishing credentials as repository-wide secrets.

## New Google Cloud project

Use [Google Cloud Shell](https://shell.cloud.google.com/) with permission to create a project. Replace the example ID with a globally unique lowercase ID. Run the following in Bash. Stop on any error. For an existing project skip the create command. The two providers are isolated in separate pools so a testing identity cannot impersonate the production account.

```bash
set -euo pipefail
PROJECT='replace-with-unique-project-id'
gcloud projects create "$PROJECT" --name='Haus Media Play'
gcloud config set project "$PROJECT"
gcloud services enable androidpublisher.googleapis.com iam.googleapis.com iamcredentials.googleapis.com sts.googleapis.com
NUMBER=$(gcloud projects describe "$PROJECT" --format='value(projectNumber)')
for track in internal production; do
  pool="play-$track"
  account="$pool@$PROJECT.iam.gserviceaccount.com"
  gcloud iam service-accounts create "$pool" --display-name="Haus Media $track"
  gcloud iam workload-identity-pools create "$pool" --location=global
  condition="assertion.repository_id == '1518496280' && assertion.repository_owner_id == '1972691' && assertion.ref == 'refs/heads/main' && assertion.event_name == 'workflow_dispatch' && assertion.environment == '$pool' && assertion.workflow_ref == 'keiferstone/Haus-Media/.github/workflows/google-play.yml@refs/heads/main'"
  gcloud iam workload-identity-pools providers create-oidc github \
    --location=global --workload-identity-pool="$pool" \
    --issuer-uri=https://token.actions.githubusercontent.com \
    --attribute-mapping="google.subject=assertion.sub,attribute.repository_id=assertion.repository_id" \
    --attribute-condition="$condition"
  base="projects/$NUMBER/locations/global/workloadIdentityPools/$pool"
  gcloud iam service-accounts add-iam-policy-binding "$account" \
    --role=roles/iam.workloadIdentityUser \
    --member="principalSet://iam.googleapis.com/$base/attribute.repository_id/1518496280"
  echo "$pool"
  echo "PLAY_WIF_PROVIDER=$base/providers/github"
  echo "PLAY_SERVICE_ACCOUNT=$account"
done
```

Set the two printed values as **environment variables** in each corresponding GitHub environment. Do not create Google service account key files. In Play Console → Users and permissions, invite each service account with access to Haus Media only. Grant app read access and Release apps to testing tracks for internal. For production grant app read access and Release to production, exclude devices, and use Play App Signing. Avoid account administration or financial permissions. See [Google federation guidance](https://cloud.google.com/iam/docs/workload-identity-federation-with-deployment-pipelines) and [Play permissions](https://support.google.com/googleplay/android-developer/answer/9844686).

## Signing only in play-internal

The upload keystore is sensitive. Keep an encrypted backup and decide whether to entrust a copy to GitHub Actions. Only after the environment rules are verified, the following optional commands use an authenticated GitHub CLI from the original Windows profile. They transmit the existing upload key and its password as two encrypted environment secrets. Do not run them in a recorded or shared terminal. Never paste either value into chat or commit it.

```powershell
$repo = 'keiferstone/Haus-Media'
$private = Join-Path $HOME '.haus-media-signing'
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$private/upload.p12")) |
    gh secret set HAUS_UPLOAD_STORE_BASE64 --repo $repo --env play-internal
if ($LASTEXITCODE) { throw 'Keystore upload failed' }
$protected = (Get-Content "$private/upload.dpapi" -Raw).Trim() | ConvertTo-SecureString
[Net.NetworkCredential]::new('', $protected).Password |
    gh secret set HAUS_UPLOAD_PASSWORD --repo $repo --env play-internal
if ($LASTEXITCODE) { throw 'Password upload failed' }
```

## Running the workflow

From Actions → Android → Run workflow choose main and a numeric version code. Run verify first. It checks the Fastlane lanes, builds an unsigned bundle and runs Android lint without Google or signing credentials. Pull requests and pushes affecting Android or deployment code run the same checks with a test version code. For local checks use Ruby 3.3, bundle install, bundle exec ruby fastlane/test_release.rb and bundle exec fastlane lanes.

- **internal** builds, signs and uploads a new version. Use 8 or higher and never reuse a code already sent to Play. Change versionName in android/app/build.gradle.kts when the user-facing version changes. A one-day unsigned AAB artifact is visible in public workflow runs. After submission, a separate job creates a notes-only `android-code-<version code>` prerelease at the build commit; it does not become the latest server release. A submission does not guarantee Play availability.
- **production** takes the exact code of the sole completed internal release, including 7 if tested. Verify the run title, tested code and source commit before approving the pending deployment in GitHub. This submits a full production rollout subject to Play eligibility, review and managed publishing. It never rebuilds, signs or uploads another binary. It stops on a different active internal code or an unfinished production rollout. Do not edit releases in Play Console during the run.

A failed or interrupted submission may already have reached Play. Check the track in Play Console before retrying. If submission succeeded but GitHub release recording failed, inspect the tag and release before rerunning the failed recording job. If manual recovery is needed, use the internal build's exact commit and version code, create a notes-only prerelease with `--latest=false`, and do not upload the bundle again. For signing key rotation update the pinned upload certificate SHA-256 in the workflow as well as the secrets.

Production also checks the GitHub run review history for explicit approval by keiferstone on play-production. If a run fails, start a new dispatch for a fresh approval. Reruns cannot reuse previous approvals.
