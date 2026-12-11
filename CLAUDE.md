# Legado fork: smart web search

Notes for an AI agent (Claude Code) that works in this repository, also in a cloud session.

## What this fork is

- A fork of the Android novel reader Legado (`LegadoTeam/legado`). Kotlin, package `io.legado.app`.
- Work branch: `smart-web-search`. The pull request of this branch goes to `master` of this fork.
- The feature: the user searches the web in the in-app browser, opens a novel page, and taps
  `加入书架`. The app writes a book source (书源) for that site by itself and adds the book.
  Book sources that exist stay as they are.

## Where the code is

Paths are below `app/src/main/java/io/legado/app/`.

- `model/smart/SmartBookImporter.kt`: the import. It finds the chapter list, makes the rules,
  tests them, and saves the source and the book.
- `model/smart/SmartPageAnalyzer.kt`: reads a page (chapter list, chapter text, book details).
  No Android classes, so unit tests can run it.
- `model/smart/SmartSourceRules.kt`: makes the rules of a book source.
- `model/smart/SmartSiteCheck.kt`: shows the site check (Cloudflare) to the user when it blocks
  an automatic source.
- `ui/browser/SmartCheckActivity.kt`: the small window of that site check. A see-through screen
  with a card at the top right. It is a `WebViewActivity` and can become the full browser.
- `model/smart/SmartCheckWatch.kt`: reads the state of the check page and says what the small
  window does. No Android classes. It has the script that finds the check box in the page.
- `model/smart/SmartLoadLog.kt`: the addresses that the browser page loaded. The import uses
  them to find the full chapter list of a page with a "show all chapters" button.
- `model/smart/WebSearchEngines.kt`: the web search engines.
- `ui/browser/WebViewActivity.kt`, `ui/browser/WebViewModel.kt`: the in-app browser and its
  `加入书架` button.
- `ui/book/search/SearchActivity.kt`: web search is the default search (pref `webSearchDefault`).
- Tests: `app/src/test/java/io/legado/app/model/smart/` (`SmartPageAnalyzerTest.kt`,
  `SmartCheckWatchTest.kt`).

## How to build and test

- Do not build on a local PC or in a sandbox. The build needs the Android SDK and much time.
- Push to `smart-web-search`. The workflow `.github/workflows/smart-search.yml` then runs
  `:app:testAppDebugUnitTest --tests "io.legado.app.model.smart.*"` and builds the APK.
  It takes about 14 minutes. A newer push cancels the older run (shown as "cancelled").
- The APK is the artifact `legado-smart-search-apk` on the page of the run. The package name
  ends with `.releaseA`, so it installs next to the normal app.
- Only a test on a phone proves a change in the browser or in an import. Say what is not proven.

## Rules of the owner

- A push to `smart-web-search` is permitted. It starts a build.
- Ask first before each of these: a merge to `master`, a pull request to `LegadoTeam/legado`,
  a public release.
- Commits use the identity `Deon <71481299+Deonchest@users.noreply.github.com>`. Do not put a
  private email address or other private data into this public repository.
- Fix all the listed problems first. Then let a second agent review each batch of changes,
  fix what it finds, and review again until it is clear.
- Report in short, simple English: what was done, did it work, what to do now.
- A fix must be general. Do not write code for one website only.

## Things that are easy to get wrong

- Line endings are mixed (CRLF in most files, LF in some). Keep the line endings of each file.
- A rule that starts with `@js:` must not contain `{{`, `@get:`, `@put:`, `##`, or `$` and a digit.
- `shouldInterceptRequest` and other browser callbacks can run on a background thread.
- A book source that the app made has `loginCheckJs = java.smartSiteCheck(result)` and a header
  rule that gives the real user agent of the web view. Cloudflare binds its pass to that agent.
