package com.recursive_pineapple.matter_manipulator.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import net.minecraftforge.common.util.ForgeDirection;

import com.recursive_pineapple.matter_manipulator.common.items.manipulator.Location;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMConfig;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMConfig.VoxelAABB;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.PlaceMode;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.Transform;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicPlacement;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicRef;

import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import sun.misc.Unsafe;

class SchematicCropTests {

    private static SchematicRef ref(int x, int y, int z) {
        SchematicRef ref = new SchematicRef();
        ref.id = ref.name = "a";
        ref.sizeX = x;
        ref.sizeY = y;
        ref.sizeZ = z;
        return ref;
    }

    /** The constructor needs the game's items. */
    private static MMConfig newConfig() {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (MMConfig) ((Unsafe) field.get(null)).allocateInstance(MMConfig.class);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static MMConfig config(Transform transform) {
        MMConfig config = newConfig();
        config.placements = new ArrayList<>();
        config.placeMode = PlaceMode.SCHEMATIC;
        config.schematic = ref(5, 7, 9);
        config.coordC = new Location(0, 100, 64, -200);
        config.transform = transform;
        return config;
    }

    /** Every rotation, with and without a flip. */
    private static List<Transform> transforms() {
        List<Transform> out = new ArrayList<>();
        out.add(null);

        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 4; y++) {
                for (int z = 0; z < 4; z++) {
                    Transform transform = new Transform();
                    transform.rotate(ForgeDirection.EAST, x);
                    transform.rotate(ForgeDirection.UP, y);
                    transform.rotate(ForgeDirection.SOUTH, z);
                    transform.flipX = (x + y + z) % 2 == 1;
                    out.add(transform);
                }
            }
        }

        return out;
    }

    private static VoxelAABB pasted(MMConfig config) {
        VoxelAABB box = config.getPasteVisualDeltas(null, true);
        return new VoxelAABB(box.min(), box.max());
    }

    @Test
    void croppingDoesNotMoveTheSchematic() {
        for (Transform transform : transforms()) {
            MMConfig config = config(transform);
            Location origin = config.getSchematicOrigin();
            VoxelAABB whole = pasted(config);

            config.setCropCorner(false, new Vector3i(1, 2, 1));
            config.setCropCorner(true, new Vector3i(3, 3, 3));

            assertEquals(origin, config.getSchematicOrigin());
            assertEquals(new Vector3i(1, 2, 1), config.getCropCorner(false));
            assertEquals(new Vector3i(3, 3, 3), config.getCropCorner(true));

            // the corners are along the world's axes, whatever the rotation
            assertEquals(whole.min().add(1, 2, 1), pasted(config).min());
            assertEquals(whole.min().add(3, 3, 3), pasted(config).max());

            config.replaceSchematic(config.schematic.withoutCrop());

            assertEquals(new Location(0, 100, 64, -200), config.coordC);
        }
    }

    @Test
    void cropsBetweenPositionsInTheWorld() {
        for (Transform transform : transforms()) {
            MMConfig config = config(transform);
            Vector3i min = pasted(config).min();

            Vector3i start = config.toSchematic(new Vector3i(min).add(2, 4, 1));
            // this one's outside
            Vector3i end = config.toSchematic(new Vector3i(min).add(1, -50, 3));

            config.replaceSchematic(config.schematic.withCrop(start, end));

            assertEquals(new Vector3i(min).add(1, 0, 1), pasted(config).min());
            assertEquals(new Vector3i(min).add(2, 4, 3), pasted(config).max());
        }
    }

    @Test
    void cornersStopAtEachOtherAndTheEdge() {
        MMConfig config = config(null);

        config.setCropCorner(true, new Vector3i(2, 100, 8));
        assertEquals(new Vector3i(2, 6, 8), config.getCropCorner(true));

        config.setCropCorner(false, new Vector3i(4, -3, 0));
        assertEquals(new Vector3i(2, 0, 0), config.getCropCorner(false));
        assertEquals(new Vector3i(2, 6, 8), config.getCropCorner(true));
    }

    @Test
    void goesThroughEveryLayer() {
        for (Transform transform : transforms()) {
            MMConfig config = config(transform);
            VoxelAABB whole = pasted(config);

            for (int y = whole.min().y; y <= whole.max().y; y++) {
                assertTrue(config.moveCropLayer(true));
                assertEquals(y, pasted(config).min().y);
                assertEquals(y, pasted(config).max().y);
            }

            assertFalse(config.moveCropLayer(true));
        }
    }

    @Test
    void movesByTheHeightOfTheCrop() {
        MMConfig config = config(null);
        config.setCropCorner(true, new Vector3i(4, 2, 8));

        config.moveCropLayer(true);
        assertEquals(3, config.getCropCorner(false).y);
        assertEquals(5, config.getCropCorner(true).y);

        config.moveCropLayer(true);
        assertEquals(4, config.getCropCorner(false).y);
        assertEquals(6, config.getCropCorner(true).y);
    }

    @Test
    void newVersionsKeepTheCrop() {
        SchematicRef cropped = ref(5, 7, 9).withCrop(new Vector3i(1, 0, 6), new Vector3i(3, 6, 8));

        SchematicRef larger = ref(6, 10, 9).withCropOf(cropped);
        assertEquals(new Vector3i(1, 0, 6), larger.getMin());
        assertEquals(new Vector3i(3, 9, 8), larger.getMax());

        SchematicRef smaller = ref(3, 7, 5).withCropOf(cropped);
        assertEquals(new Vector3i(1, 0, 0), smaller.getMin());
        assertEquals(new Vector3i(2, 6, 4), smaller.getMax());
    }

    @Test
    void restoresAnEarlierPaste() {
        for (Transform transform : transforms()) {
            MMConfig config = config(transform);
            config.arraySpan = new Vector3i(1, 0, 0);
            config.setCropCorner(false, new Vector3i(1, 2, 1));
            Location paste = config.coordC;
            SchematicRef pasted = config.schematic;
            config.startPlacement();

            SchematicPlacement placement = config.getPlacement();

            config.schematic = ref(2, 2, 2);
            config.coordC = null;
            config.transform = null;
            config.arraySpan = null;
            assertNull(config.getPlacement());

            config.restorePlacement(placement);

            assertEquals(paste, config.coordC);
            assertEquals(pasted, config.schematic);
            assertEquals(placement, config.getPlacement());
        }
    }

    @Test
    void theSchematicIsOnlyUsedInItsOwnMode() {
        MMConfig config = config(null);
        config.coordA = config.coordB = new Location(0, 1, 2, 3);
        config.placeMode = PlaceMode.COPYING;

        assertFalse(config.usesSchematic());
        assertEquals(config.coordA, config.getSourceA());

        // and the copied region isn't used in this one
        config.placeMode = PlaceMode.SCHEMATIC;
        config.schematic = null;
        assertNull(config.getSourceA());
    }
}
