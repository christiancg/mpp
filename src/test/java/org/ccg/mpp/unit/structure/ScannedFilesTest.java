package org.ccg.mpp.unit.structure;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class ScannedFilesTest {
    @Test
    public void test_build_output_and_hidden_files_are_not_scanned() {
        assertTrue(ScannedFiles.scanned("clients/typescript/src/project.ts"));
        assertTrue(ScannedFiles.scanned(".github/workflows/sanity_check.yml"));
        assertFalse(ScannedFiles.scanned("clients/typescript/node_modules/pkg/index.js"));
        assertFalse(ScannedFiles.scanned("clients/java/mpp-client/target/classes/A.class"));
        assertFalse(ScannedFiles.scanned("clients/python/.mypy_cache/cache.json"));
        assertFalse(ScannedFiles.scanned("clients/java/.flattened-pom.xml"));
    }
}
