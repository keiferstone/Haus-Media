# Publishing Haus Media with Fastlane

The Android workflow runs credential-free checks on pull requests and pushes to main. Internal Play uploads use manual dispatch on main and short-lived Google credentials. The workflow cannot promote builds to production. It does not update screenshots, store text, privacy URLs or app content declarations; complete those in Play Console.

## First upload

Open the existing Haus Media app in Play Console. Choose internal testing, create a release and enroll in Play App Signing with a Google-generated distribution key. Upload the signed HausMedia-1.0.0.aab from dist/Google-Play-1.0.0 (com.keiferstone.hausmedia, code 7). Check the package and signing information before confirming. Complete required declarations, add testers and roll out to internal testing. A draft is insufficient for promotion. See [Fastlane setup](https://docs.fastlane.tools/actions/upload_to_play_store/) and [Play API access](https://developers.google.com/android-publisher/getting_started).

## GitHub protections before credentials

In repository Settings → Environments, create play-internal. Choose Selected branches and tags and add a **branch** rule for main only. Configure any required reviewers and disable administrator bypass. Review workflow and release code before merging. Do not store publishing credentials as repository-wide secrets.

## New Google Cloud project

Use [Google Cloud Shell](https://shell.cloud.google.com/) with permission to create a project. Replace the example ID with a globally unique lowercase ID. Run the following in Bash. Stop on any error. For an existing project skip the create command.

```bash
set -euo pipefail
PROJECT='replace-with-unique-project-id'
gcloud projects create "$PROJECT" --name='Haus Media Play'
gcloud config set project "$PROJECT"
gcloud services enable androidpublisher.googleapis.com iam.googleapis.com iamcredentials.googleapis.com sts.googleapis.com
NUMBER=$(gcloud projects describe "$PROJECT" --format='value(projectNumber)')
pool="play-internal"
account="$pool@$PROJECT.iam.gserviceaccount.com"
gcloud iam service-accounts create "$pool" --display-name="Haus Media internal"
gcloud iam workload-identity-pools create "$pool" --location=global
condition="assertion.repository_id == '1518496280' && assertion.repository_owner_id == '1972691' && assertion.ref == 'refs/heads/main' && assertion.event_name == 'workflow_dispatch' && assertion.environment == '$pool' && assertion.workflow_ref == 'keiferstone/Haus-Media/.github/workflows/android.yml@refs/heads/main'"
gcloud iam workload-identity-pools providers create-oidc github \
  --location=global --workload-identity-pool="$pool" \
  --issuer-uri=https://token.actions.githubusercontent.com \
  --attribute-mapping="google.subject=assertion.sub,attribute.repository_id=assertion.repository_id" \
  --attribute-condition="$condition"
base="projects/$NUMBER/locations/global/workloadIdentityPools/$pool"
gcloud iam service-accounts add-iam-policy-binding "$account" \
  --role=roles/iam.workloadIdentityUser \
  --member="principalSet://iam.googleapis.com/$base/attribute.repository_id/1518496280"
echo "PLAY_WIF_PROVIDER=$base/providers/github"
echo "PLAY_SERVICE_ACCOUNT=$account"
```

Set the two printed values as **environment variables** in play-internal. Do not create Google service account key files. In Play Console → Users and permissions, invite the service account with access to Haus Media only. Grant app read access and Release apps to testing tracks; do not grant production, account administration or financial permissions. See [Google federation guidance](https://cloud.google.com/iam/docs/workload-identity-federation-with-deployment-pipelines) and [Play permissions](https://support.google.com/googleplay/android-developer/answer/9844686).

For an existing provider created for `google-play.yml`, update its attribute condition to reference `android.yml` before running the workflow. In Cloud Shell, select the existing project and run:

```bash
condition="assertion.repository_id == '1518496280' && assertion.repository_owner_id == '1972691' && assertion.ref == 'refs/heads/main' && assertion.event_name == 'workflow_dispatch' && assertion.environment == 'play-internal' && assertion.workflow_ref == 'keiferstone/Haus-Media/.github/workflows/android.yml@refs/heads/main'"
gcloud iam workload-identity-pools providers update-oidc github \
  --location=global --workload-identity-pool=play-internal --attribute-condition="$condition"
```

The workflow no longer uses the old production environment or identity. Review and revoke any unused production permissions separately; this change does not modify Google Cloud or Play Console permissions. Play Console users with production access can still release directly, so restrict those permissions separately if internal testing must be mandatory.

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

From Actions → Android → Run workflow choose main and **verify** or **upload**. Verify builds an unsigned bundle and runs tests and lint without Google or signing credentials. Pull requests and pushes affecting Android or deployment code run the same checks with a test version code. For local checks use Ruby 3.3, bundle install, bundle exec ruby fastlane/test_release.rb and bundle exec fastlane lanes.

- **upload** selects one more than the highest code currently listed by Play for bundles, APKs and tracks, or used by an `android-code-<version code>` GitHub tag, whichever is higher. It builds, signs and uploads that version to internal testing, then creates a notes-only prerelease at the build commit without changing the latest server release. The selected code appears in the run summary. Change versionName in android/app/build.gradle.kts when the user-facing version changes. Submission does not guarantee Play availability.

A failed or interrupted submission may already have reached Play. Do not edit releases in Play Console during a run. Concurrent changes or reused codes cause publication to fail rather than overwrite a release. Check Play and GitHub before retrying; start a new workflow run to allocate a fresh code. If submission succeeded but GitHub release recording failed, inspect the tag and release before rerunning only the failed recording job. If manual recovery is needed, use the internal build's exact commit and version code, create a notes-only prerelease with `--latest=false`, and do not upload the bundle again. For signing key rotation update the pinned upload certificate SHA-256 in the workflow as well as the secrets.

The workflow only submits to internal testing. Further promotion, if desired, is performed separately in Play Console.
