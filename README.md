# Asterion Solver

A fast astrometric plate solver, written in Java.

Give it an image of the night sky, and it tells where the telescope was pointing, the scale of the image,
its orientation, and a precise WCS including optical distortion. It doesn't need to know anything about the
image: solving is *blind* by default, and takes a few milliseconds once stars are extracted.

- **Fast**: a 61 megapixel raw frame is read, analyzed and solved blindly in about 50 ms, process
  startup included. The search itself takes 2 to 10 ms.
- **Precise**: solutions are refined against Gaia DR3 or Tycho-2 with proper motions applied at the date of
  the image, and SIP distortion polynomials whose order is chosen automatically. Typical residuals are 0.1″.
- **Robust**: a bayesian verification step makes false positives extremely unlikely, and tolerates
  spurious detections, missing stars and distortion.
- **Embeddable**: the solver is a Java library with a single dependency, usable from any JVM application.
  The command line tool is a native executable for Linux, macOS and Windows, which needs no Java runtime.
- **Drop-in replacement for ASTAP**: imaging programs which call ASTAP can call Asterion instead, see
  [ASTAP compatibility mode](#astap-compatibility-mode).

## Installation

Download the archive of your platform from the [releases](https://github.com/asterion-solver/asterion/releases):
Linux (x86-64 or ARM64, such as a Raspberry Pi 4 or 5), macOS (Apple Silicon) or Windows. Unzip it,
and put the `asterion` executable in a directory of your `PATH`: it's the only file needed, and it needs no Java
runtime. The archive also contains `asterion-web`, the [web interface](#web-interface), which works the same way.

On macOS, executables downloaded with a browser are blocked until they are allowed:
`xattr -d com.apple.quarantine asterion asterion-web`, in the directory of the executables.

## Quick start

Download a catalog, once:

```
asterion --download-catalog tycho2
```

Then solve images, which can be FITS files (including compressed ones), PNG, JPEG, TIFF, BMP, or the raw files of
cameras (CR2, CR3, NEF, ARW, DNG, PEF, ORF, RW2, RAF...), whose JPEG image made by the camera is solved, with the pixel
size and the date of their EXIF data. Color images are solved from the sum of their channels (the luma of JPEG
images, which is decoded alone), and color profiles are ignored:

```
$ asterion M33.fits
M33.fits: solved in 38 ms (read 17, detect 13, solve 8)
  Center:    01h 33m 52.08s, +30° 38' 38.4"  (23.46701°, +30.64400°)
  Scale:     0.9112 "/px
  Field:     2.424° x 1.617°
  Focal:     851 mm (3.76 µm pixels)
  Rotation:  -130.611° east of north, flipped
  Stars:     878 matched out of 1000, RMS 0.07" (0.08 px)
  Objects:   M 33 (Triangulum Galaxy, Triangulum Pinwheel), IC 136, IC 139, IC 134, IC 140, and 12 more
```

Useful options (see `asterion --help` for all of them):

| Option                            | Description                                                                 |
|-----------------------------------|-----------------------------------------------------------------------------|
| `--wcs`                           | writes the solution next to the image, as a FITS header in a `.wcs` file     |
| `-o`, `--output`                  | writes a copy of the image with the solution in its header; a directory when solving several images |
| `-u`, `--update`                  | writes the solution in the header of the image itself (uncompressed FITS only) |
| `--plain`                         | prints progress as plain lines instead of a live display (automatic when not in a terminal) |
| `--json`                          | prints results as JSON, including the WCS keywords; `--json=all` adds the matched stars, as in the CSV file of `--matches` |
| `--matches`                       | writes the matched stars (pixel and sky coordinates, magnitudes) as a CSV file, see below |
| `--ra`, `--dec`, `--radius`       | restricts the search to a region of the sky                                 |
| `--scale-low`, `--scale-high`, `--fov` | restricts the scale of the image                                       |
| `--no-hints`                      | ignores the position and scale found in the FITS header                     |
| `--pixel-size`                    | pixel size in µm, binning included, to report the focal length (read from `XPIXSZ` in FITS headers) |
| `--sip-order`                     | order of the distortion polynomials: 0 to disable, automatic by default      |

When the header of an image tells where the telescope was pointing (`RA`/`DEC`, `OBJCTRA`/`OBJCTDEC`, or a
previous solution) or its scale (`PIXSCALE`, `SCALE`, `SECPIX`, or `FOCALLEN` and `XPIXSZ`), these hints order
the search: first around that position, at any scale, then the whole sky at that scale, then at any scale.
Wrong hints can't prevent an image from being solved, they only make it slower. `--no-blind` keeps the search
around the position of the header, `--no-hints` ignores the header. `--ra`, `--dec` and `--radius` are limits
rather than hints: the region is searched from its center, and never beyond.

In an interactive terminal, long operations (installing catalogs, solving several images) show their
progress live: the steps which are running stay at the bottom of the terminal while results scroll above
them. Ctrl+C cancels. The output is plain text when it isn't a terminal, with `--json`, or with `--plain`.

The CSV file of `--matches` has a line per star of the image which was matched with the catalog, as has the `matches`
array of `--json=all`, whose fields are the same in camel case (`residualArcsec`, `catalogMag`, `fluxAdu`...):

| Column            | Content                                                                                        |
|-------------------|------------------------------------------------------------------------------------------------|
| `x`, `y`          | its position in the image, in pixels, the center of the first pixel being (0, 0)              |
| `ra`, `dec`       | the position of the catalog star at the date of the image, in degrees                          |
| `residual_arcsec` | the distance between the two according to the solution                                        |
| `catalog_mag`     | the magnitude of the catalog star: Gaia G for the Gaia catalogs, V estimated from Tycho BT and VT for Tycho-2 |
| `flux_adu`        | the sum of the pixels of the star in the image, background subtracted, in ADU, the color channels added |
| `instrumental_mag`| `-2.5 log10(flux_adu)`                                                                         |
| `snr`             | the signal-to-noise ratio of the peak of the star                                              |
| `saturated`       | 1 if its light is clipped, which makes its flux too low                                        |

For the stars which aren't saturated, `catalog_mag - instrumental_mag` is about the same for all: the zero point of
the image, apart from the color of each star. That only holds for linear images, such as the FITS files of astronomy
cameras: JPEG images aren't linear, nor camera raw files, of which Asterion reads the embedded JPEG image.

The exit code is 0 when all images are solved, 1 when some can't be solved, 2 for invalid options or
errors (no catalog installed, for example), and 130 when cancelled.

## Catalogs

Catalogs are downloaded already indexed, from the [releases of the catalog
repository](https://github.com/asterion-solver/catalogs/releases). They are stored in `~/.asterion/catalogs`
unless `--catalog-dir` or the `ASTERION_CATALOGS` environment variable says otherwise.
`asterion --list-catalogs` shows what is installed and what is available, as JSON with `--json`.

With `--json`, `--download-catalog` prints its progress for the programs which run it, as a JSON object per
line. Each object has an `event`:

| Event       | Fields                                                                                   |
|-------------|------------------------------------------------------------------------------------------|
| `step`      | `step`, its description, then `total` (when known) and `unit` of its work                |
| `progress`  | `step`, `completed`, `total` (when known), `unit`, `fraction` from 0 to 1 (when known), `bytes` (for downloads) |
| `detail`    | `step`, and a `message` about it                                                          |
| `done`      | `step`, which is finished                                                                |
| `info`      | `message`                                                                                |
| `installed` | `catalog`, `file`, the index which is installed, and its `size` in bytes                 |

An interrupted download resumes where it stopped the next time.

### Which catalog?

Choose the catalog from the field of view of your images, along their shorter side. Each catalog also
solves fields which are wider than its minimum: one catalog is enough.

| Resolution | Catalog     | Content                                                   | Fields of view    | Download | Index  |
|------------|-------------|-----------------------------------------------------------|-------------------|----------|--------|
| Standard   | `tycho2`    | Tycho-2: 2.5 million stars, to magnitude 12               | 0.7° (42′) and up | 295 MB   | 378 MB |
| High       | `gaia-500`  | Gaia DR3, the 500 brightest stars of each square degree: 21 million stars | 0.15° (9′) and up | 1.5 GB | 1.9 GB |
| High+      | `gaia-1000` | Gaia DR3, 1000 stars per square degree: 41 million stars  | 0.15° (9′) and up, sometimes 0.12° (7′) | 3.1 GB | 3.7 GB |
| Very high  | `gaia-2000` | Gaia DR3, 2000 stars per square degree: 83 million stars  | 0.1° (6′) and up  | 6.1 GB   | 7.4 GB |
| Ultra      | `gaia-3000` | Gaia DR3, 3000 stars per square degree: 122 million stars | about 0.08° (5′) and up, estimated | 10.7 GB | 12.9 GB |

These limits were measured by solving fields of the Digitized Sky Survey blindly, at two places of the sky,
except for `gaia-3000`, whose limit is computed from its density.
Images with fewer stars, such as very short exposures, may need a wider field.

There is no upper limit: images taken with wide angle lenses solve too, up to about 130° across, including
landscapes where the sky is above a foreground. The first time such an image is searched, the quads of each
catalog which are wide enough for it are gathered in a small file next to its index, `<catalog>.astx.wide`,
which takes a second; the file is used from then on, and built again if the catalog is updated.

The longest focal length each catalog handles, for some common sensors, reducers and Barlow lenses included:

| Sensor (shorter side)        | Standard (`tycho2`) | High (`gaia-500`) | Very high (`gaia-2000`) |
|------------------------------|---------------------|-------------------|-------------------------|
| Full frame, IMX455 (24 mm)   | 2,000 mm            | 9,000 mm          | 14,000 mm               |
| APS-C, IMX571 (15.7 mm)      | 1,300 mm            | 6,000 mm          | 9,000 mm                |
| IMX533 (11.3 mm)             | 900 mm              | 4,300 mm          | 6,500 mm                |
| IMX585 (6.3 mm)              | 500 mm              | 2,400 mm          | 3,600 mm                |
| IMX462 (3.1 mm)              | 250 mm              | 1,200 mm          | 1,800 mm                |

`gaia-1000` handles the focal lengths of `gaia-500`, and sometimes 25% more.

For other sensors, the field of view in degrees is 57.3 × the height of the sensor in mm / the focal
length in mm.

Installed catalogs are used together. Adding `tycho2` to a Gaia catalog doesn't hurt: it contains the
brightest stars, which Gaia measures poorly.

### Other catalogs

Gaia DR3 can be installed with any density, from 10 to 10,000 stars per square degree: `gaia-<N>`,
for example `gaia-1000`. These catalogs aren't published already indexed: they are built from the stars
of Gaia DR3, which are queried from the [ESA Gaia archive](https://gea.esac.esa.int/archive/) and its mirrors at
[ARI Heidelberg](https://gaia.ari.uni-heidelberg.de/), [GAVO](https://dc.g-vo.org/),
[NOIRLab](https://datalab.noirlab.edu/) and [IRSA](https://irsa.ipac.caltech.edu/): each region of the sky
is downloaded from one of them at random, and from another one when it fails. The same happens for the
other catalogs when the releases can't be reached; `tycho2` then comes from the
[CDS](https://cdsarc.cds.unistra.fr/viz-bin/cat/I/259).

Building an index needs about 80 bytes of memory per star: 2 GB for `gaia-500`, 7 GB for `gaia-2000`.
Beyond that, it uses the memory which is available, and works in several passes when there is little,
which is slower: it adapts to the memory left by the other programs which run on the machine. The
downloaded stars and a temporary file need about twice the size of the index on disk, besides the index.

Gaia selections have the same density all over the sky, instead of a limiting magnitude: this is
what solving needs, and keeps the Milky Way from making catalogs huge.

## ASTAP compatibility mode

Programs which know how to call [ASTAP](https://www.hnsky.org/astap.htm), such as N.I.N.A., CCDciel or
SharpCap, can use Asterion instead: started under the name `astap` (or `astap_cli`), the executable
accepts the command line of ASTAP and writes its files. Copy or link it under that name, and point the
program to it:

```bash
ln -s "$(command -v asterion)" ~/bin/astap      # Windows: copy asterion.exe to astap.exe
asterion astap -f image.fits -r 30 -fov 1.7     # the same mode, without renaming
```

The [web interface](#web-interface) does it with a button: it installs `astap` (a link, or a copy on Windows)
next to the executables of the archive.

This is a **best effort** emulation, following the [specification](docs/astap-interface.md) which was
written from the manual, the outputs of `astap_cli` and the source of N.I.N.A. and CCDciel:

- `-f`, `-r`, `-fov` (height in degrees), `-ra` (hours), `-spd` (declination + 90), `-z`, `-o`, `-sip`,
  `-wcs`, `-update` (FITS files only) and `-log` are supported. When the command line gives no position
  or scale, they are read from the FITS header.
- The options which tune ASTAP's own algorithm or star database (`-s`, `-t`, `-m`, `-check`, `-d`,
  `-D`, `-speed`, `-progress`) are accepted and ignored: the catalogs of Asterion are used. `-analyse`
  and `-extract` are not supported.
- `<image>.ini` is always written, `<image>.wcs` (text, or a FITS header with `-wcs`) when the image is
  solved, with the formats of ASTAP. The exit codes are the ones of the ASTAP manual: 0 solved, 1 no
  solution, 2 not enough stars, 16 unreadable image, 32 no catalog installed.
- Each command line received is logged in `~/.asterion/astap-calls.log`, to help with programs which
  don't behave as expected.

## Web interface

`asterion-web` is a web interface to the solver, in its own native executable, which is in the archive of
the releases next to `asterion`. It solves the images
which are uploaded to it, with the options of the command line tool, and lists and installs catalogs:

```
$ asterion-web
Asterion Solver 0.2.0, web interface: http://127.0.0.1:7531/
Opening it in your browser. If it doesn't open, click the address above (Ctrl+click in some terminals), or type it in a web browser
Catalogs: /home/user/.asterion/catalogs
Press Ctrl+C to stop
```

It opens the interface in the default browser, unless `--no-browser` is given, or there's no desktop to open it
on, such as over SSH. Otherwise, click the address, which some terminals only do on Ctrl+click (Cmd+click on macOS),
or type it in a browser. `--port` changes the port (0 for any free one), `--catalog-dir` the directory
of the catalogs. The port can also be chosen in the options of the page, which saves it in
`~/.asterion/web.properties` for the next start; `--port` takes precedence over it. The interface only accepts connections from the same machine; `--host 0.0.0.0` opens it to
the network, without any access control. An installed catalog can be disabled from the page, and enabled again:
it stays on disk, but isn't used to solve, which is saved in the same file.

The page is in English or in French: the language of the browser by default, which the menu at the top of the
page changes, and the browser remembers. A "?" next to each option of a solve explains it.

An image can also be given on the command line, `asterion-web image.fits`: the interface opens in the browser
and solves it. On Windows, this is what dropping an image on `asterion-web.exe`, or on a shortcut to it, does.

In Chrome and Edge, the file picker opens in the directory of the last image you picked, from one session to
the next; other browsers decide for themselves. That picker refuses symbolic links: the page then offers the
standard dialog, which opens them. Dropping a file on the page works everywhere. The image is solved as soon as
it is chosen, with the options of the page: the Solve button solves it again, after a change of the options.

A solution comes with two charts, north up and east left: where the image is among the constellations, with
the name of its constellation, and the stars of the catalog around it, the ones which were matched being
circled. The constellation lines are those of [Marc van der Sluys](https://github.com/MarcvdSluys/ConstellationLines)
(CC BY 4.0), see [the credits of the sky data](asterion-web/third-party/sky-data.md).

A solution is shown on a view of the sky: the image where it is, upright as it was taken or north up, with
the grid of coordinates, the directions of north and east, the constellations and the outlines of the deep sky
objects around it, which can be moved and zoomed with the mouse, a finger or its buttons, up to 8 pixels of the
screen for each pixel of the image; its zoom is shown, and a button sets it to 100 %, a pixel of the screen for
each pixel of the image. The picture of the image is made by the browser, or by the
server for the formats which browsers can't display, such as FITS files: a reduced one, then the image at its
size once the view is zoomed in on it. The view can be saved as a JPEG image, as it is, where the image keeps its
resolution, and so can the whole image at its size, with its annotations.

When the web interface runs from the archive, next to `asterion`, it offers to install the `astap` executable of
the [ASTAP compatibility mode](#astap-compatibility-mode) there, for the programs which call ASTAP.

A solution can be downloaded as a FITS image with the solution in its header (for FITS images; compressed
ones are written uncompressed), as a FITS header alone (a `.wcs` file, like those of astrometry.net and of
`asterion --wcs`), as the list of matched stars (CSV) or as JSON. To make this possible, the server keeps
the last 10 solved images for an hour, within 4 GB, in a temporary directory which it deletes when it stops.

Its API is what the page uses, which other programs can call too. Its definition, as OpenAPI 3.1, is served at
`/api/openapi.yaml`: tools such as Swagger UI or client generators can read it there.

| Request | Answer |
|---|---|
| `GET /api/catalogs` | the catalogs which are installed and available, and the installations in progress |
| `POST /api/install?name=gaia-500` | starts installing a catalog |
| `POST /api/solve?name=image.fits&ra=…&dec=…&radius=…&fov=…` | solves the image sent as the body of the request, with the JSON output of `asterion --json`, its constellation, its outline on the sky and the positions of the matched stars |
| `GET /api/download?id=…&format=fits` | a solved image, by the `download.id` of its solution: `fits` for the image with its solution, `wcs` for the header alone, `csv` for the matched stars |
| `GET /api/thumbnail?id=…` | the thumbnail of a solved image, as a PNG file: the image reduced and stretched, the first row at the bottom when the `Asterion-Row-Order` header of the answer is `bottom-up`, like FITS files whose header doesn't say otherwise |
| `GET /api/settings`, `POST /api/settings?port=…` | the port the server listens on when it starts, and saves it |
| `GET /api/astap`, `POST /api/astap` | whether the ASTAP compatible executable can be installed next to `asterion`, and installs it |
| `GET /api/openapi.yaml` | the definition of the API |
| `GET /api/stars?ra=…&dec=…&radius=…&catalog=…&count=…` | the brightest stars of a catalog in a cone of up to 30°, as (right ascension, declination, level), the level of the index telling their brightness |
| `GET /api/opened` | the image given on the command line, which the page solves, its name in the `Asterion-File-Name` header |
| `GET /api/objects?ra=…&dec=…&radius=…&count=…` | the most prominent deep sky objects in a cone of up to 90°, described as the ones of a solution, and their number in the cone |

## PixInsight and Siril

A script solves the active image of PixInsight with Asterion and writes the solution in it, where
PixInsight's own tools find it. It is installed from its PixInsight update repository,
`https://asterion-solver.github.io/asterion/pixinsight/`: see [integrations/pixinsight](integrations/pixinsight/README.md).
Another one does the same for the loaded image of Siril, with SIP distortion: see
[integrations/siril](integrations/siril/README.md). Both list and download catalogs.

## How it works

1. **Star extraction**. The background of the image and its noise are estimated, then stars are detected
   and measured precisely. Hot pixels are rejected, and raw frames of color sensors are binned 2x2. The size
   of each detection tells stars from galaxies and nebulae, and how concentrated its light is tells them from
   the knots of nebulae, which stretched images are full of: the detections which look like stars are
   searched first.
2. **Geometric hashing**. Groups of four stars are described by a code which doesn't depend on the position,
   scale and orientation of the image, as in [astrometry.net](https://arxiv.org/abs/0910.2233). An index
   contains millions of such groups, built from the brightest stars of each region of the sky at all
   scales, and those of the image are looked up in it, brightest stars first, by all the processors at
   once: each one searches its share of the stars, and all stop as soon as one has found the image.
   Neighbouring stars which must be in the image too reject most false matches immediately. Images taken
   with wide angle lenses stretch the shapes of these groups away from their center, so when nothing else
   works, the sharpest stars are moved to a stereographic projection of the image, which keeps shapes, for a
   range of focal lengths, and a match tells the exact focal length and where the camera was pointed.
3. **Verification**. Each match is a hypothesis about where the image is. Catalog stars are compared with
   the stars of the image until the odds that the match is right reach a billion to one, or get too low.
4. **Refinement**. All the stars of the image are matched with the deepest catalog, with proper motions
   applied at the date of the image, and the simplest model which describes the image well is kept: a
   TAN projection, with SIP distortion polynomials when the optics need them.

## Performance

Measured on 63 raw frames of 6 to 61 megapixels (ZWO ASI6200MC and QHY8L cameras, fields of 2.5°), with a
Ryzen 9 9950X. Times are the wall clock time of the whole command, including process startup and reading
a 117 MB file. Accuracy is the RMS distance between the Gaia DR3 position of the stars of the image and
their position according to the solution.

| Solver                                          | Solved | Median time | Slowest | Median accuracy |
|-------------------------------------------------|--------|-------------|---------|-----------------|
| Asterion, blind, `tycho2` + `gaia-500`           | 63/63  | 0.05 s      | 0.06 s  | 0.11″           |
| Asterion, blind, `tycho2` only                   | 63/63  | 0.04 s      | 0.06 s  | 0.26″           |
| ASTAP 2026.09.01, D50, position and scale from header | 62/63  | 0.35 s      | 4.1 s   | 0.46″           |
| ASTAP 2026.09.01, D50, blind (scale from header) | 63/63  | 2.2 s       | 6.5 s   | 0.47″           |

The engine of astrometry.net was tried on 9 of these frames, through the `astrometry` Python package
with the 4100 series of indexes: it solves them blindly in 0.2 to 0.7 s *once stars are extracted*, a
step for which Asterion needs 2 to 10 ms, and its solutions have residuals of 0.3″ to 1.2″.

Other observations:

- All the 677 frames of 7 nights of imaging which contain stars are solved blindly, as well as 20 fields
  of the Digitized Sky Survey from 12′ to 6° wide.
- When an image can't be solved, the search of the whole sky ends in 1 to 5 seconds.

See [benchmarks](benchmarks/README.md) for the method.

## Using the library

The solver is also a library, which other programs embed to solve images without starting a process for each
one: a Java library, and a native library for programs in C, C++, Python and other languages, which solves
the pixels they have in memory, such as the frames of a camera. See [DEVELOPERS.md](DEVELOPERS.md#using-the-library) for
the Java library, and [asterion-lib/README.md](asterion-lib/README.md) for the native one, which each release
publishes as `asterion-library-<version>.zip`: the application doesn't need it. Python programs install it with
`pip install asterion-solver`, see [its documentation](asterion-lib/src/main/python/README.md).

## License

Apache License, version 2.0.

This software is based in part on the work of the Independent JPEG Group: its JPEG decoder reproduces parts of
the IJG JPEG library, release 6b, see [third-party/ijg-libjpeg.md](third-party/ijg-libjpeg.md). The deep sky objects
it names come from [OpenNGC](https://github.com/mattiaverga/OpenNGC) (CC BY-SA 4.0), see
[third-party/openngc.md](third-party/openngc.md), and from the catalogs of nebulae of Sharpless, van den Bergh and
Lynds, retrieved from VizieR, see [third-party/vizier-nebulae.md](third-party/vizier-nebulae.md).

This software uses data from the Tycho-2 catalogue (Høg et al., 2000) and from the European Space Agency
mission Gaia, processed by the Gaia Data Processing and Analysis Consortium.
