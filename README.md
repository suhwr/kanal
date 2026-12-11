# my-cloudstream

Personal [CloudStream](https://github.com/recloudstream/cloudstream) extension repository with Indonesian anime providers.

## Providers

| Provider | Site | Content |
|---|---|---|
| Otakudesu | otakudesu.blog | Indonesian-subbed anime |
| Sokuja | x6.sokuja.uk | Indonesian-subbed anime |

## Install

In CloudStream, go to **Settings → Extensions → Add repository** and paste:

```
https://raw.githubusercontent.com/suhwr/my-cloudstream/master/repo.json
```

Then install the providers from the repository list. They are tagged as Indonesian (`id`), so make sure that language is enabled in the extension filter.

## Building

Every push to `master` runs the GitHub Actions workflow, which runs the unit tests and builds each provider. The `.cs3` files and `plugins.json` are pushed to the `builds` branch.

To build locally you need JDK 17 and the Android SDK:

```
./gradlew test make makePluginsJson
```

## Project layout

Each provider is its own Gradle module (`Otakudesu/`, `Sokuja/`):

- `*Parser.kt`: turns the site's HTML/JSON into plain data classes. It has no CloudStream dependency, so it is unit tested against saved pages in `src/test/resources`.
- `<Name>.kt`: the CloudStream `MainAPI` that fetches pages and maps the parsed data.
- `TextClean.kt`: title and text cleanup helpers.

Video links are resolved with CloudStream's built-in extractors.

## Contributing

Issues and pull requests are welcome, especially when a site changes its layout or domain. Please update the saved test page and the parser together.

## Disclaimer

This repository does not host any video. It only reads publicly available pages from third-party sites.
