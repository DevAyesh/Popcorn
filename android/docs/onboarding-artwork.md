# Private onboarding artwork

A normal repository checkout must build without the supplied third-party
artwork. Popcorn can use its own branding and interface miniatures without an
asset manifest or an internet connection. Do not commit or distribute user
artwork, private manifest URLs, screenshots that show uncleared posters, or
an APK built with the private preview artwork.

Use Python 3.10+ with Pillow installed in your local environment. Run from
the repository root and use the real paths to your private copies:

```sh
python android/tools/prepare_onboarding_artwork.py \
  --manifest '/private/artwork.json' \
  --offline-zip '/private/Popcorn-Offline-Previews.zip' \
  --remote-zip '/private/Popcorn-UploadThing.zip' \
  --output '/private/popcorn-onboarding-assets'
```

The output directory must not already exist. It holds only `artwork.json`
and seven `onboarding/*-preview.webp` images. The optional remote archive is
checked without extracting any of its 21 full-size posters. The tool checks
the composite ID/category keys, title pairing, exact filenames and size
claims, and actually decodes each supplied WebP to check its dimensions.
Keep all inputs and the generated overlay outside source control. Local
artwork validation does not give redistribution permission.

## Optional URL mapping

If artwork is cleared for hosting and you have uploaded it yourself, create
a private JSON map with the **exact poster filenames** as keys and their
public HTTPS URLs as values. Add `--mapping '/private/poster-urls.json'
--host '<app-id>.ufs.sh'` to the command and choose a fresh output directory.
A partial mapping is fine. Only HTTPS URLs on the exact declared host with
a plain `/f/<file-key>` path are accepted. Tokens, redirects, query strings,
and mixed hosts are not configuration inputs. The tool writes the host into
the private manifest, never makes network requests, and reports the filenames
that still have no usable URL. The distributed placeholder is deliberately
not a usable URL. The development build must be explicitly configured to
use the private assets root; public CI builds must not receive it.

Build an explicitly private debug APK from the Android directory:

```sh
./gradlew :app:assembleDebug -PpopcornPrivateAssets=/private/popcorn-onboarding-assets
```

Omit that argument for the clean public CI configuration. The private overlay is
never used for release builds; CI rejects the property altogether. Keep a
private APK and any captures showing it out of public Actions artifacts.

Run source-only validation tests:

```sh
python -m unittest discover -s android/tools -p 'test_prepare_onboarding_artwork.py'
```
