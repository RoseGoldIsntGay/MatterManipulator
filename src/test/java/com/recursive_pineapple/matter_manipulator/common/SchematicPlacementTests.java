package com.recursive_pineapple.matter_manipulator.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.Collectors;

import com.recursive_pineapple.matter_manipulator.common.items.manipulator.Location;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicPlacement;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicRef;

import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

class SchematicPlacementTests {

    private final SchematicPlacement placement = new SchematicPlacement(new Location(0, 1, 2, 3), null, null);

    private static SchematicRef ref(String id) {
        SchematicRef ref = new SchematicRef();
        ref.id = id;
        return ref;
    }

    private String versionsBefore(String id) {
        return placement.getVersionsBefore(ref(id)).stream().map(ref -> ref.id).collect(Collectors.joining(","));
    }

    @Test
    void unfinishedFirstPasteIsNotAnUpdate() {
        placement.start(ref("a"));
        // otherwise the terrain that's left would count as changed by hand
        assertEquals("", versionsBefore("a"));

        placement.finish(ref("a"));
        assertEquals("a", versionsBefore("a"));
    }

    @Test
    void remembersUnfinishedVersions() {
        placement.start(ref("a"));
        assertEquals("a", versionsBefore("b"));

        placement.start(ref("b"));
        assertEquals("a", versionsBefore("b"));
        assertEquals("a,b", versionsBefore("c"));

        // finishing late must not count for the version that replaced it
        placement.finish(ref("a"));
        assertEquals("a", versionsBefore("b"));
    }

    @Test
    void forgetsTheOldestVersions() {
        for (String id : "a,b,c,d,e,f".split(",")) {
            placement.start(ref(id));
            placement.finish(ref(id));
        }

        assertEquals("c,d,e,f", versionsBefore("f"));
    }

    private static SchematicRef layers(String id, int from, int to) {
        SchematicRef ref = ref(id);
        ref.sizeX = ref.sizeZ = 5;
        ref.sizeY = 30;
        return ref.withCrop(new Vector3i(0, from, 0), new Vector3i(4, to, 4));
    }

    private void paste(SchematicPlacement placement, SchematicRef ref) {
        placement.start(ref);
        placement.finish(ref);
    }

    @Test
    void partsAddUp() {
        for (int y = 0; y < 30; y++) {
            // the ones in between come last
            int layer = y < 15 ? y * 2 : (y - 15) * 2 + 1;
            paste(placement, layers("a", layer, layer));
        }

        assertEquals(1, placement.versions.size());
        assertFalse(placement.versions.get(0).isCropped());
    }

    @Test
    void separatePartsStaySeparate() {
        paste(placement, layers("a", 0, 1));
        paste(placement, layers("a", 5, 6));
        paste(placement, layers("b", 2, 4));

        assertEquals("a,a,b", versionsBefore("b"));
    }

    @Test
    void stackedPartsStaySeparate() {
        SchematicPlacement stacked = new SchematicPlacement(new Location(0, 1, 2, 3), null, new Vector3i(1, 0, 0));
        paste(stacked, layers("a", 0, 1));
        paste(stacked, layers("a", 2, 3));

        assertEquals(2, stacked.versions.size());
    }

    @Test
    void croppingAnUnfinishedFirstPasteIsNotAnUpdate() {
        placement.start(layers("a", 0, 29));
        placement.start(layers("a", 0, 4));

        assertTrue(placement.getVersionsBefore(layers("a", 0, 4)).isEmpty());
    }

    @Test
    void onlyMatchesTheSamePlace() {
        assertTrue(placement.isAt(new Location(0, 1, 2, 3), null, new Vector3i()));
        assertFalse(placement.isAt(new Location(1, 1, 2, 3), null, null));
        assertFalse(placement.isAt(new Location(0, 1, 2, 4), null, null));
        assertFalse(placement.isAt(new Location(0, 1, 2, 3), null, new Vector3i(1, 0, 0)));
    }
}
