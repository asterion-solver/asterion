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
package me.champeau.asterion.cli;

import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MainTest {
    private static CommandLine.ParseResult parse(String... args) {
        return new CommandLine(new Main()).setCaseInsensitiveEnumValuesAllowed(true).parseArgs(args);
    }

    /** The images of the command line. */
    private static List<String> images(CommandLine.ParseResult result) {
        return result.commandSpec().positionalParameters().getFirst().getValue();
    }

    @Test
    void jsonWithoutAValueIsFollowedByTheImages() {
        var result = parse("--json", "image.fits", "all");
        assertEquals(Main.JsonContent.SUMMARY, result.matchedOptionValue("--json", null));
        assertEquals(List.of("image.fits", "all"), images(result));
        result = parse("image.fits", "--json");
        assertEquals(Main.JsonContent.SUMMARY, result.matchedOptionValue("--json", null));
        assertEquals(List.of("image.fits"), images(result));
    }

    @Test
    void jsonTakesAValueWhichIsAttachedToIt() {
        var result = parse("--json=all", "image.fits");
        assertEquals(Main.JsonContent.ALL, result.matchedOptionValue("--json", null));
        assertEquals(List.of("image.fits"), images(result));
        assertThrows(CommandLine.ParameterException.class, () -> parse("--json=everything", "image.fits"));
    }

    @Test
    void jsonIsOff() {
        var result = parse("image.fits");
        assertFalse(result.hasMatchedOption("--json"));
        assertNull(result.matchedOptionValue("--json", null));
    }
}
