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

import me.champeau.asterion.wcs.Wcs;

import java.util.List;

/**
 * An astrometric solution.
 *
 * @param wcs the world coordinate system of the image
 * @param raDeg the right ascension of the center of the image, in degrees
 * @param decDeg the declination of the center of the image, in degrees
 * @param pixelScale the scale of the image, in arcseconds per pixel
 * @param rotationDeg the position angle of the Y axis of the image, in degrees east of north
 * @param flipped true if the image is mirrored, see {@link Wcs#flipped()}
 * @param fieldWidthDeg the width of the field of view, in degrees
 * @param fieldHeightDeg the height of the field of view, in degrees
 * @param matchedStars the number of stars of the image which were matched with the catalog
 * @param rmsArcsec the RMS distance between matched stars and their catalog position, in arcseconds
 * @param logOdds the confidence in the solution: logarithm of the odds ratio between a true and a false match
 * @param indexName the name of the index which solved the image
 * @param matches the stars of the image which were matched with the catalog
 */
public record Solution(
        Wcs wcs,
        double raDeg,
        double decDeg,
        double pixelScale,
        double rotationDeg,
        boolean flipped,
        double fieldWidthDeg,
        double fieldHeightDeg,
        int matchedStars,
        double rmsArcsec,
        double logOdds,
        String indexName,
        List<Match> matches) {
    /**
     * The focal length of the optics which took the image.
     *
     * @param pixelSizeMicrons the size of the pixels of the image, in micrometers, binning included
     * @return the focal length, in millimeters
     */
    public double focalLengthMm(double pixelSizeMicrons) {
        return 206.264806 * pixelSizeMicrons / pixelScale;
    }

    /** The width of the image, in pixels. */
    public int width() {
        return (int) Math.round(fieldWidthDeg * 3600 / pixelScale);
    }

    /** The height of the image, in pixels. */
    public int height() {
        return (int) Math.round(fieldHeightDeg * 3600 / pixelScale);
    }

    /**
     * A star of the image which was identified in the catalog, with its magnitude in the catalog and its light in the image.
     * For the stars which aren't saturated, {@code catalogMagnitude - instrumentalMagnitude()} is about the same for all:
     * the zero point of the image, apart from the color of each star. That only holds for linear images, such as FITS
     * files: JPEG images, and camera raw files, of which the solver reads the embedded JPEG image, aren't linear.
     *
     * @param x the abscissa of the star in the image, in pixels
     * @param y the ordinate of the star in the image, in pixels
     * @param raDeg the right ascension of the catalog star at the date of the image, in degrees
     * @param decDeg the declination of the catalog star at the date of the image, in degrees
     * @param residualArcsec the distance between the catalog star and the position of the image star according to the solution
     * @param catalogMagnitude the magnitude of the catalog star: Gaia G for the Gaia catalogs, V estimated from Tycho BT and VT
     * for Tycho-2, or NaN if unknown
     * @param flux the light of the star in the image: the sum of its pixels, background subtracted, in ADU of the image, the
     * color channels added; for stars which weren't detected by the solver, the flux they were given. NaN if unknown
     * @param snr the signal-to-noise ratio of the peak of the star in the image, or NaN if unknown
     * @param saturated whether the light of the star is clipped in the image, which makes its flux too low
     */
    public record Match(
            double x,
            double y,
            double raDeg,
            double decDeg,
            double residualArcsec,
            double catalogMagnitude,
            double flux,
            double snr,
            boolean saturated) {
        /** A match whose magnitude and light aren't known. */
        public Match(double x, double y, double raDeg, double decDeg, double residualArcsec) {
            this(x, y, raDeg, decDeg, residualArcsec, Double.NaN, Double.NaN, Double.NaN, false);
        }

        /** The magnitude of the star in the image, {@code -2.5 log10(flux)}, or NaN if its flux isn't known or positive. */
        public double instrumentalMagnitude() {
            return flux > 0 ? -2.5 * Math.log10(flux) : Double.NaN;
        }
    }
}
