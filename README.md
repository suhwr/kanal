# kanal

Extension repository for [CloudStream](https://github.com/recloudstream/cloudstream) with Indonesian streaming providers.

## Providers

| Provider | Site | Content |
|---|---|---|
| Alqanime | alqanime.net | Indonesian-subbed anime |
| Anichin | anichin.moe | Indonesian-subbed donghua |
| Animasu | animasu.love | Indonesian-subbed anime |
| DramaQu | dramaqu.pro | Indonesian-subbed Asian dramas |
| Idlix | idlix.casa | Indonesian-subbed movies and TV series |
| Kuramanime | kuramanime.ing | Indonesian-subbed anime |
| Kuronime | kuronime.sbs | Indonesian-subbed anime |
| Layarkaca21 | layarkaca21.co | Indonesian-subbed movies and TV series |
| NekoPoi | nekopoi.care | Indonesian-subbed hentai & JAV (NSFW) |
| Oppadrama | v3.oppadrama.cc | Indonesian-subbed Asian dramas and movies |
| Otakudesu | otakudesu.blog | Indonesian-subbed anime |
| Rebahin | rebahin21.stream | Indonesian-subbed movies and TV series |
| Samehadaku | samehadaku.li | Indonesian-subbed anime |
| Sokuja | x6.sokuja.uk | Indonesian-subbed anime |

## Install

In CloudStream, go to **Settings → Extensions → Add repository** and paste:

```
https://raw.githubusercontent.com/suhwr/kanal/master/repo.json
```

Then install the providers from the repository list. They are tagged as Indonesian (`id`), so make sure that language is enabled in the extension filter.

## Building

Every push to `master` runs the GitHub Actions workflow, which runs the unit tests and builds each provider. The `.cs3` files and `plugins.json` are pushed to the `builds` branch.

To build locally you need JDK 17 and the Android SDK:

```
./gradlew test make makePluginsJson
```

## Project layout

Each provider is its own Gradle module (`Otakudesu/`, `Kuronime/`, ...):

- `*Parser.kt`: turns the site's HTML/JSON into plain data classes. It has no CloudStream dependency, so it is unit tested against saved pages in `src/test/resources`.
- `<Name>.kt`: the CloudStream `MainAPI` that fetches pages and maps the parsed data.
- `lib/`: code shared by every provider: text cleanup, resolution labels for links, parsers and base providers for the WordPress anime (`Theme`) and movie (`Muvipro`) themes, and direct host extractors (`HostParse`, `Emit`).

Video links are resolved with CloudStream's built-in extractors.

## Contributing

Issues and pull requests are welcome, especially when a site changes its layout or domain. Please update the saved test page and the parser together.

## Disclaimer

This repository does not host any video. It only reads publicly available pages from third-party sites.
