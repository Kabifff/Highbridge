# Releasing Highbridge

One version number covers both editions. For each release:

1. In `app/build.gradle.kts`, raise `versionCode` by 1 and set `versionName`.
2. Add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (500 characters max).
3. Build with the release key set up (see README, "Release signing"):
   ```
   ./gradlew bundleLiteRelease     # Google Play: app/build/outputs/bundle/liteRelease/app-lite-release.aab
   ./gradlew assembleFullRelease   # GitHub: app/build/outputs/apk/full/release/app-full-release.apk
   ./gradlew assembleLiteRelease   # optional GitHub download of the lite edition
   ```
4. Commit and push. On GitHub, draft a new release with a new tag `v<versionName>` (for example
   `v0.2.0`) and publish it. The Release workflow builds the signed full and lite APKs and attaches
   them; GitHub adds the source code archives the GPL asks for. F-Droid builds from these tags.
5. For Google Play, run the Release workflow by hand (Actions › Release › Run workflow) and
   download the `.aab` from the run's artifact, or build it locally with `bundleLiteRelease`.

Store screenshots and graphics are drawn from the real app:
```
./gradlew :app:testLiteDebugUnitTest --tests '*StoreScreenshots*' --tests '*StoreGraphics*' -Phb.shots
```

Files in this folder:
- `fdroid/com.stpaulmesh.highbridge.yml`: the F-Droid build recipe.
- Store listing text lives in `fastlane/metadata/android/en-US/`, which both F-Droid and Play tools read.

## F-Droid

F-Droid builds the lite edition itself, from the `v<versionName>` tags, with the recipe in
`fdroid/com.stpaulmesh.highbridge.yml`: no Google Play services (the recipe deletes `wear`,
`app/play.gradle.kts` and `app/src/play`), no self-updates (`app/src/selfupdate`), no Python or
downloaded code (`-Phb.liteOnly=true`), and only Maven Central and Google's Maven repository (the
recipe takes out the Google mirror of Maven Central in `settings.gradle.kts`). It also deletes
`desktop` and `web`, which aren't part of the Android app (`web/e2e/package.json` has no lockfile,
which F-Droid's scanner refuses). F-Droid signs its builds with its own key, so its copies can't
update GitHub or Play installs, or the other way round.

To submit:
1. On GitLab, fork https://gitlab.com/fdroid/fdroiddata and copy `fdroid/com.stpaulmesh.highbridge.yml`
   to `metadata/com.stpaulmesh.highbridge.yml`. It builds the newest release only, which is what a
   new app is submitted with.
2. Commit with the message `New App: com.stpaulmesh.highbridge` and open a merge request. Its
   pipeline runs F-Droid's checks and a test build; answer the reviewers' questions there.
3. After it's merged, F-Droid finds new versions from the tags by itself (`AutoUpdateMode`), so
   releasing stays as above.

F-Droid asks for apps to have been developed in public for about six months, so a submission
before late May 2027 may be asked to wait.
