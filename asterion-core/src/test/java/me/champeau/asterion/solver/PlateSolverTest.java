/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package me.champeau.asterion.solver;

import me.champeau.asterion.SyntheticSky;
import me.champeau.asterion.image.ImageHints;
import me.champeau.asterion.image.StarList;
import me.champeau.asterion.index.IndexBuilder;
import me.champeau.asterion.index.IndexOptions;
import me.champeau.asterion.math.Sphere;
import me.champeau.asterion.progress.ProgressListener;
import me.champeau.asterion.wcs.Wcs;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlateSolverTest {
    private static final int WIDTH = 1600;
    /** The number of stars of the lists given to the solver. */
    private static final int STAR_LIST_SIZE = 150;
    private static final int HEIGHT = 1200;
    private static SyntheticSky sky;
    private static PlateSolver solver;

    @BeforeAll
    static void buildIndex(@TempDir Path directory) throws IOException {
        // 7 stars per square degree
        sky = new SyntheticSky(300_000, 42);
        var file = directory.resolve("synthetic.astx");
        IndexBuilder.build(sky.stars(), "synthetic", IndexOptions.defaults(), file, ProgressListener.none());
        solver = PlateSolver.open(file);
    }

    @Test
    void indexDescribesItself() {
        var index = solver.indexes().getFirst();
        assertEquals("synthetic", index.name());
        assertEquals(300_000, index.starCount());
        assertEquals(SyntheticSky.EPOCH, index.epoch());
        assertTrue(index.quadCount() > 100_000);
        assertTrue(Math.toDegrees(index.maxQuadDiam()) > 20);
        assertTrue(Math.toDegrees(index.minQuadDiam()) < 2);
    }

    @ParameterizedTest
    @CsvSource({
            // ra, dec, scale, rotation, flipped
            "83.8, -5.4, 20, 30, false",
            "0.02, 12, 25, -170, true",
            "359.9, -45, 12, 95, false",
            "200, 89.6, 18, 10, false",
            "310, -89.9, 30, -60, true",
            "120, 60, 60, 0, false",
            "45, 20, 150, 45, true",
    })
    void solvesImagesBlindly(double ra, double dec, double scale, double rotation, boolean flipped) {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, ra, dec, scale, rotation, flipped);
        var image = sky.render(truth, WIDTH, HEIGHT, 7);
        var result = solver.solve(image, ImageHints.none(), SolverOptions.defaults());
        assertTrue(result.solved(), "not solved with " + result.stars().size() + " stars");
        var solution = result.solution().orElseThrow();
        assertEquals(scale, solution.pixelScale(), scale * 1e-3);
        assertEquals(flipped, solution.flipped());
        assertEquals(0, angleDifference(rotation, solution.rotationDeg()), 0.02);
        assertTrue(solution.matchedStars() >= 10);
        // the solution is accurate to a small fraction of a pixel all over the image
        for (var p : new double[][]{{0, 0}, {WIDTH - 1, 0}, {WIDTH / 2.0, HEIGHT / 2.0}, {0, HEIGHT - 1}, {WIDTH - 1, HEIGHT - 1}}) {
            var error = SyntheticSky.separation(truth, solution.wcs(), p[0], p[1]);
            assertTrue(error < 0.2 * scale, "error of " + error + "\" at " + p[0] + ", " + p[1]);
        }
        assertTrue(solution.rmsArcsec() < 0.15 * scale, "RMS of " + solution.rmsArcsec() + "\"");
    }

    @ParameterizedTest
    @CsvSource({
            // ra, dec, rotation, flipped
            "83.8, -5.4, 30, false",
            "200, 55, -140, true",
    })
    void solvesWideFieldsWithAForeground(double ra, double dec, double rotation, boolean flipped) {
        // a wide angle lens: the corners of the image are 45° from its axis, which the lower two
        // thirds of the image hide, like the foreground of a landscape: the stars are far from the
        // center, where the shapes of the gnomonic projection are stretched
        var focal = Math.hypot(WIDTH, HEIGHT) / 2;
        var scale = 1 / (focal * Sphere.ARCSEC);
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, ra, dec, scale, rotation, flipped);
        var image = sky.render(truth, WIDTH, HEIGHT, 11);
        var random = new Random(3);
        var horizon = (int) (0.35 * HEIGHT);
        for (var y = horizon; y < HEIGHT; y++) {
            for (var x = 0; x < WIDTH; x++) {
                image.data()[y * WIDTH + x] = (float) (900 + 8 * random.nextGaussian());
            }
        }
        var result = solver.solve(image, ImageHints.none(), SolverOptions.defaults());
        assertTrue(result.solved(), "not solved with " + result.stars().size() + " stars");
        var solution = result.solution().orElseThrow();
        assertEquals(scale, solution.pixelScale(), scale * 1e-3);
        assertEquals(flipped, solution.flipped());
        assertEquals(0, angleDifference(rotation, solution.rotationDeg()), 0.02);
        assertTrue(solution.matchedStars() >= 10);
        for (var p : new double[][]{{0, 0}, {WIDTH - 1, 0}, {WIDTH / 2.0, 0}, {WIDTH / 4.0, horizon - 1}, {WIDTH - 1, horizon - 1}}) {
            var error = SyntheticSky.separation(truth, solution.wcs(), p[0], p[1]);
            assertTrue(error < 0.2 * scale, "error of " + error + "\" at " + p[0] + ", " + p[1]);
        }
    }

    @Test
    void measuresTheLightOfTheStarsWhichWereMatched() {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, 83.8, -5.4, 20, 30, false);
        var result = solver.solve(sky.render(truth, WIDTH, HEIGHT, 19), ImageHints.none(), SolverOptions.defaults());
        var matches = result.solution().orElseThrow().matches();
        // the synthetic stars are gaussians of sigma 1.4 pixels, whose peak is 300 at magnitude 11: their flux is
        // 2 pi 1.4^2 300 at magnitude 11, which makes the zero point 11 + 2.5 log10(2 pi 1.4^2 300)
        var zeroPoint = 11 + 2.5 * Math.log10(2 * Math.PI * 1.4 * 1.4 * 300);
        var differences = matches.stream()
                .filter(m -> !m.saturated() && m.snr() > 20)
                .mapToDouble(m -> m.catalogMagnitude() - m.instrumentalMagnitude())
                .sorted()
                .toArray();
        assertTrue(differences.length >= 10, differences.length + " stars");
        var median = differences[differences.length / 2];
        assertEquals(zeroPoint, median, 0.02);
        // most stars agree, apart from the ones close to another star
        var close = Arrays.stream(differences).filter(d -> Math.abs(d - median) < 0.05).count();
        assertTrue(close >= 0.9 * differences.length, close + " of " + differences.length + " stars agree");
        for (var match : matches) {
            assertEquals(-2.5 * Math.log10(match.flux()), match.instrumentalMagnitude(), 1e-9);
        }
        // the JSON of asterion --json=all has them, the one of asterion --json doesn't
        var all = SolutionJson.of("image.fits", result, true);
        assertEquals(matches.size(), all.split("\"catalogMag\":", -1).length - 1, all);
        assertTrue(all.contains("\"matches\":[{\"x\":"), all);
        assertEquals(SolutionJson.of("image.fits", result), SolutionJson.of("image.fits", result, false));
        assertFalse(SolutionJson.of("image.fits", result).contains("\"matches\""));
    }

    @Test
    void measuresTheWidthOfTheStarsWhichWereMatched() {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, 83.8, -5.4, 20, 30, false);
        var image = sky.render(truth, WIDTH, HEIGHT, 13);
        // the frame of a camera with little signal: more spots of noise and hot pixels, narrower than stars, than stars
        var random = new Random(17);
        for (var spot = 0; spot < 3000; spot++) {
            var cx = 3 + random.nextDouble() * (WIDTH - 6);
            var cy = 3 + random.nextDouble() * (HEIGHT - 6);
            var peak = 100 + 100 * random.nextDouble();
            for (var y = (int) cy - 2; y <= (int) cy + 2; y++) {
                for (var x = (int) cx - 2; x <= (int) cx + 2; x++) {
                    var d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                    image.data()[y * WIDTH + x] += (float) (peak * Math.exp(-d2 / (2 * 0.6 * 0.6)));
                }
            }
        }
        var result = solver.solve(image, ImageHints.none(), SolverOptions.defaults());
        assertTrue(result.solved());
        // the stars are gaussians whose sigma is 1.4 pixels
        var fwhm = 1.4 * 2 * Math.sqrt(2 * Math.log(2));
        assertTrue(result.stars().medianFwhm() < 0.7 * fwhm, "median width of the detections: " + result.stars().medianFwhm());
        assertEquals(fwhm, result.fwhmPixels(), 0.05 * fwhm);
    }

    @Test
    void solvesStarLists() {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, 150, 35, 22, 77, false);
        var result = solver.solve(starList(truth, 0.2, 0), WIDTH, HEIGHT, ImageHints.none(), SolverOptions.defaults());
        assertTrue(result.solved());
        assertTrue(SyntheticSky.separation(truth, result.solution().orElseThrow().wcs(), 800, 600) < 3);
        assertTrue(result.focalLengthMm().isEmpty());
        // 22"/px with 9 µm pixels is a focal length of 84.4 mm
        var withPixelSize = solver.solve(starList(truth, 0.2, 0), WIDTH, HEIGHT, ImageHints.none(),
                SolverOptions.builder().pixelSize(9).build());
        assertEquals(206.264806 * 9 / 22, withPixelSize.focalLengthMm().orElseThrow(), 0.1);
    }

    @Test
    void searchesAroundTheHintedPositionWhateverTheHintedScale() {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, 150, 35, 22, 77, false);
        // a scale which is 5 times too small, like a wrong focal length in a FITS header
        var hints = ImageHints.builder().position(152, 33).pixelScale(22 / 5.0).build();
        var result = solver.solve(starList(truth, 0.2, 0), WIDTH, HEIGHT, hints, SolverOptions.defaults());
        assertTrue(result.solved());
        assertTrue(result.stats().usedHints(), "solved around the hinted position");
        assertTrue(SyntheticSky.separation(truth, result.solution().orElseThrow().wcs(), 800, 600) < 3);
    }

    @Test
    void searchesBeyondAWrongHintedPosition() {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, 150, 35, 22, 77, false);
        var hints = ImageHints.builder().position(300, -40).pixelScale(22).build();
        var result = solver.solve(starList(truth, 0.2, 0), WIDTH, HEIGHT, hints, SolverOptions.defaults());
        assertTrue(result.solved());
        assertTrue(SyntheticSky.separation(truth, result.solution().orElseThrow().wcs(), 800, 600) < 3);
        // without a blind search, the hinted position is the only one which is searched
        var withoutFallback = solver.solve(starList(truth, 0.2, 0), WIDTH, HEIGHT, hints,
                SolverOptions.builder().blindFallback(false).build());
        assertFalse(withoutFallback.solved());
    }

    @Test
    void neverSearchesBeyondTheRegionOfTheOptions() {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, 150, 35, 22, 77, false);
        var outside = SolverOptions.builder().position(300, -40, 5).build();
        assertFalse(solver.solve(starList(truth, 0.2, 0), WIDTH, HEIGHT, ImageHints.none(), outside).solved());
        // a wide region is searched from its center first, then entirely
        var wide = SolverOptions.builder().position(170, 20, 40).build();
        var result = solver.solve(starList(truth, 0.2, 0), WIDTH, HEIGHT, ImageHints.none(), wide);
        assertTrue(result.solved());
        assertFalse(result.stats().usedHints(), "a region of the options isn't a hint");
    }

    @Test
    void toleratesSpuriousAndMissingStars() {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, 222, -62, 22, 200, true);
        // one star out of four is missing, and there are as many artifacts as stars
        var stars = starList(truth, 0.3, 0.25);
        var random = new Random(9);
        var x = new double[2 * stars.size()];
        var y = new double[2 * stars.size()];
        for (var i = 0; i < stars.size(); i++) {
            x[2 * i] = stars.x(i);
            y[2 * i] = stars.y(i);
            x[2 * i + 1] = random.nextDouble() * WIDTH;
            y[2 * i + 1] = random.nextDouble() * HEIGHT;
        }
        var result = solver.solve(StarList.of(x, y), WIDTH, HEIGHT, ImageHints.none(), SolverOptions.defaults());
        assertTrue(result.solved());
        assertTrue(SyntheticSky.separation(truth, result.solution().orElseThrow().wcs(), 800, 600) < 5);
    }

    @Test
    void stopsWhenCancelled() throws Exception {
        // random stars, which are searched for seconds, cancelled by another thread
        var random = new Random(8);
        var x = new double[150];
        var y = new double[150];
        for (var i = 0; i < x.length; i++) {
            x[i] = random.nextDouble() * WIDTH;
            y[i] = random.nextDouble() * HEIGHT;
        }
        var cancelled = new AtomicBoolean();
        var options = SolverOptions.builder().timeout(Duration.ofSeconds(60)).cancellation(cancelled::get).build();
        try (var canceller = Executors.newSingleThreadScheduledExecutor()) {
            canceller.schedule(() -> cancelled.set(true), 100, TimeUnit.MILLISECONDS);
            var start = System.nanoTime();
            var result = solver.solve(StarList.of(x, y), WIDTH, HEIGHT, ImageHints.none(), options);
            var seconds = (System.nanoTime() - start) / 1e9;
            assertFalse(result.solved());
            // the search lasts seconds when it isn't cancelled
            assertTrue(seconds < 1, "stopped after " + seconds + " s");
        }
        // the options of solves which aren't cancelled are equal
        assertEquals(SolverOptions.defaults(), SolverOptions.builder().build());
    }

    @Test
    void doesNotSolveRandomStars() {
        var random = new Random(5);
        for (var trial = 0; trial < 5; trial++) {
            var x = new double[100];
            var y = new double[100];
            for (var i = 0; i < x.length; i++) {
                x[i] = random.nextDouble() * WIDTH;
                y[i] = random.nextDouble() * HEIGHT;
            }
            var result = solver.solve(StarList.of(x, y), WIDTH, HEIGHT, ImageHints.none(),
                    SolverOptions.builder().maxQuadStars(40).timeout(Duration.ofSeconds(20)).build());
            assertFalse(result.solved(), "random stars were solved");
            assertTrue(result.stats().quads() > 1000);
        }
    }

    @Test
    void usesHintsThenFallsBackToBlind() {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, 150, 35, 22, 77, false);
        var stars = starList(truth, 0.2, 0);
        var good = ImageHints.builder().position(151, 34).pixelScale(21).build();
        var hinted = solver.solve(stars, WIDTH, HEIGHT, good, SolverOptions.defaults());
        assertTrue(hinted.solved());
        assertTrue(hinted.stats().usedHints());

        var wrong = ImageHints.builder().position(20, -70).pixelScale(3).build();
        var fallback = solver.solve(stars, WIDTH, HEIGHT, wrong, SolverOptions.defaults());
        assertTrue(fallback.solved());
        assertFalse(fallback.stats().usedHints());

        var noFallback = solver.solve(stars, WIDTH, HEIGHT, wrong, SolverOptions.builder().blindFallback(false).build());
        assertFalse(noFallback.solved());
    }

    @Test
    void honorsExplicitConstraints() {
        var truth = SyntheticSky.wcs(WIDTH, HEIGHT, 150, 35, 22, 77, false);
        var stars = starList(truth, 0.2, 0);
        assertTrue(solver.solve(stars, WIDTH, HEIGHT, ImageHints.none(),
                SolverOptions.builder().position(149, 36, 5).scale(20, 24).parity(Parity.NORMAL).build()).solved());
        assertTrue(solver.solve(stars, WIDTH, HEIGHT, ImageHints.none(),
                SolverOptions.builder().fieldOfView(9, 11).build()).solved());
        assertFalse(solver.solve(stars, WIDTH, HEIGHT, ImageHints.none(),
                SolverOptions.builder().position(10, -40, 5).build()).solved());
        assertFalse(solver.solve(stars, WIDTH, HEIGHT, ImageHints.none(),
                SolverOptions.builder().scale(40, 60).build()).solved());
        assertFalse(solver.solve(stars, WIDTH, HEIGHT, ImageHints.none(),
                SolverOptions.builder().parity(Parity.FLIPPED).build()).solved());
    }

    /**
     * The {@value STAR_LIST_SIZE} brightest stars of an image, with noisy positions.
     *
     * @param dropRatio the proportion of stars which are removed
     */
    private static StarList starList(Wcs wcs, double noise, double dropRatio) {
        var projected = sky.project(wcs, WIDTH, HEIGHT);
        var random = new Random(3);
        var n = Math.min(STAR_LIST_SIZE, projected.length / 3);
        var x = new double[n];
        var y = new double[n];
        var kept = 0;
        for (var i = 0; i < n; i++) {
            if (random.nextDouble() < dropRatio) {
                continue;
            }
            x[kept] = projected[3 * i] + noise * random.nextGaussian();
            y[kept] = projected[3 * i + 1] + noise * random.nextGaussian();
            kept++;
        }
        return StarList.of(java.util.Arrays.copyOf(x, kept), java.util.Arrays.copyOf(y, kept));
    }

    private static double angleDifference(double a, double b) {
        var d = (a - b) % 360;
        if (d > 180) {
            d -= 360;
        } else if (d < -180) {
            d += 360;
        }
        return d;
    }

    @Test
    void buildsQuadsWithCompactStarsOnly() {
        // a galaxy, detected as the brightest and largest "star", then stars, a saturated one first
        var x = new double[]{100, 200, 300, 400, 500, 600};
        var y = new double[]{100, 200, 300, 400, 500, 600};
        var flux = new float[]{1e6f, 1e5f, 1e4f, 5e3f, 2e3f, 1e3f};
        var fwhm = new float[]{40, 9, 3.2f, 3, 3, 2.8f};
        var spread = new float[]{0.3f, 1, 1, 1, 1, 1};
        var compact = PlateSolver.compactStars(new StarList(x, y, flux, fwhm, spread));
        assertEquals(5, compact.size());
        assertEquals(200, compact.x(0));
        assertEquals(1e5f, compact.flux(0));
        assertEquals(600, compact.x(4));
        // a star bloated by processing as much as the galaxy: its light is concentrated
        var bloatedFwhm = new float[]{40, 40, 3.2f, 3, 3, 2.8f};
        var bloatedConcentration = new float[]{0.3f, 1.1f, 1, 1, 1, 1};
        var kept = PlateSolver.compactStars(new StarList(x, y, flux, bloatedFwhm, bloatedConcentration));
        assertEquals(5, kept.size());
        assertEquals(200, kept.x(0));
        // knots of a nebula: the size of stars, but their light spread rather than concentrated
        var concentration = new float[]{0.3f, 0.8f, 1.1f, 0.4f, 0.95f, 1};
        var concentrated = PlateSolver.concentratedStars(new StarList(x, y, flux, fwhm, concentration));
        assertEquals(4, concentrated.size());
        assertEquals(200, concentrated.x(0));
        assertEquals(300, concentrated.x(1));
        assertEquals(500, concentrated.x(2));
        assertSame(compact, PlateSolver.concentratedStars(compact));
        // too few stars to be picky
        var few = new StarList(new double[]{1, 2, 3, 4}, new double[]{1, 2, 3, 4}, new float[]{4, 3, 2, 1}, new float[]{40, 3, 3, 3});
        assertSame(few, PlateSolver.compactStars(few));
    }

    @Test
    void rejectsFalseMatchesOfDenseFields() {
        // the Moon: hundreds of "stars", few of the catalog stars of the region matched, poorly,
        // hardly more than chance would
        assertTrue(Refiner.doubtful(150, 2750, 3.8, 27, 100));
        assertTrue(Refiner.doubtful(54, 319, 3.2, 74, 12));
        assertTrue(Refiner.doubtful(9, 886, 1.2, 21, 2));
        // small fields of a few catalog stars, most of them matched: real, whatever the residuals
        assertFalse(Refiner.doubtful(18, 27, 2.9, 55, 1));
        assertFalse(Refiner.doubtful(12, 19, 0.7, 37, 1));
        // large fields: few of the faint catalog stars match, but the residuals and the odds convince
        assertFalse(Refiner.doubtful(300, 2000, 0.3, 500, 50));
        assertFalse(Refiner.doubtful(300, 2000, 1.2, 60, 50));
        assertTrue(Refiner.doubtful(300, 2000, 2.0, 60, 50));
        assertTrue(Refiner.doubtful(300, 2000, 0.5, 30, 50));
        // landscapes: the foreground hides most of the catalog stars, but chance wouldn't match so many
        assertFalse(Refiner.doubtful(281, 1527, 0.34, 49, 0.25));
        assertTrue(Refiner.doubtful(25, 1527, 0.34, 20, 0.25));
        // small images of planets: a fair share of the few catalog stars of the field matched, but
        // the hundreds of "stars" around the planet would match about as many by chance
        assertTrue(Refiner.doubtful(19, 86, 3.1, 30, 27.8));
        assertTrue(Refiner.doubtful(24, 76, 3.3, 25, 20.9));
        assertTrue(Refiner.doubtful(8, 30, 2.8, 22, 3));
        // a dense cluster: many pairs by chance, but far more matched
        assertFalse(Refiner.doubtful(601, 31036, 0.22, 537, 43.6));
    }
}
