package com.recursive_pineapple.matter_manipulator.common;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;

import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicData;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicException;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicReader;

import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The files in resources/schematics were all exported from the same structure by gtnh-blueprint. */
class SchematicTests {

    private static final long MAX = 1 << 20;

    private static InputStream open(String file) {
        return SchematicTests.class.getResourceAsStream("/schematics/" + file);
    }

    private static SchematicData readBlueprint() throws IOException {
        return SchematicReader.readBlueprint(IOUtils.toString(open("sample-blueprint.json"), StandardCharsets.UTF_8), MAX);
    }

    private static SchematicData readFile(NBTTagCompound tag) throws IOException {
        return SchematicReader.readSchematic(CompressedStreamTools.compress(tag), id -> "test:" + id, MAX);
    }

    private static void assertBlock(SchematicData data, int x, int y, int z, String name, int meta) {
        assertEquals(name + "@" + meta, data.getBlockName(data.index(x, y, z)) + "@" + data.getMeta(data.index(x, y, z)));
    }

    private static void assertSample(SchematicData data) {
        assertEquals(4, data.width);
        assertEquals(3, data.height);
        assertEquals(5, data.length);

        assertBlock(data, 3, 0, 4, "minecraft:planks", 2);
        assertBlock(data, 0, 1, 0, "minecraft:oak_stairs", 6);
        assertBlock(data, 1, 1, 0, "minecraft:wooden_door", 2);
        assertBlock(data, 1, 2, 0, "minecraft:wooden_door", 8);
        assertBlock(data, 2, 1, 3, "minecraft:planks", 300);
        assertBlock(data, 3, 1, 0, SchematicData.AIR, 0);

        assertBlock(data, 3, 2, 4, SchematicData.SHAPE, 0);
        NBTTagCompound roof = data.getShape(data.index(3, 2, 4));
        assertEquals(SchematicData.SHAPE_TILE, roof.getString("id"));
        assertEquals("minecraft:stone", roof.getString("BaseName"));
        assertEquals(1, roof.getByte("turn"));
        assertEquals(-4, roof.getByte("offsetX"));
        assertFalse(roof.hasKey("Name2"));

        NBTTagCompound window = data.getShape(data.index(2, 2, 4));
        assertEquals(30, window.getInteger("Shape"));
        assertEquals(1, window.getInteger("BaseData"));
        assertEquals("minecraft:glass", window.getString("Name2"));

        assertBlock(data, 0, 2, 2, SchematicData.MULTIPART, 0);
        assertEquals(2, data.getParts(data.index(0, 2, 2)).tagCount());
        NBTTagCompound edge = data.getParts(data.index(0, 2, 2)).getCompoundTagAt(0);
        assertEquals("mcr_edge", edge.getString("id"));
        assertEquals("minecraft:planks_3", edge.getString("material"));
        assertEquals(37, edge.getByte("shape"));

        assertNull(data.getParts(data.index(0, 0, 0)));
        assertNull(data.getShape(data.index(0, 0, 0)));
    }

    @Test
    void readsBlueprint() throws IOException {
        SchematicData data = readBlueprint();

        assertSample(data);
        assertEquals("Test Hut", data.name);
        assertEquals(1, data.machines);
        assertBlock(data, 3, 1, 1, SchematicData.MANUAL, 0);
        assertEquals(0, data.droppedTiles);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "sample.schematic", "sample-worldedit.schematic"
    })
    void readsSchematic(String file) throws IOException {
        SchematicData data = SchematicReader.readSchematic(IOUtils.toByteArray(open(file)), id -> null, MAX);

        assertSample(data);
        assertEquals(0, data.droppedTiles);
    }

    @Test
    void survivesTransfer() throws IOException {
        byte[] bytes = readBlueprint().toBytes();
        SchematicData data = SchematicData.fromBytes(bytes, MAX);

        assertSample(data);
        assertTrue(SchematicData.isValidId(SchematicData.getId(bytes)));
        assertFalse(SchematicData.isValidId("../" + SchematicData.getId(bytes).substring(3)));
    }

    /** Two blocks with ids 0x123 and 0x456. */
    private static NBTTagCompound twoBlocks(int add) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setShort("Width", (short) 2);
        tag.setShort("Height", (short) 1);
        tag.setShort("Length", (short) 1);
        tag.setByteArray("Blocks", new byte[] {
            0x23, 0x56
        });
        tag.setByteArray("Data", new byte[] {
            1, 2
        });
        tag.setByteArray("AddBlocks", new byte[] {
            (byte) add
        });
        return tag;
    }

    @Test
    void readsHighIdsFromNibbles() throws IOException {
        SchematicData data = readFile(twoBlocks(0x41));

        assertBlock(data, 0, 0, 0, "test:" + 0x123, 1);
        assertBlock(data, 1, 0, 0, "test:" + 0x456, 2);

        // Schematica uses the other order
        NBTTagCompound tag = twoBlocks(0x14);
        NBTTagCompound mapping = new NBTTagCompound();
        mapping.setShort("minecraft:stone", (short) 0x123);
        mapping.setShort("minecraft:dirt", (short) 0x456);
        tag.setTag("SchematicaMapping", mapping);
        data = readFile(tag);

        assertBlock(data, 0, 0, 0, "minecraft:stone", 1);
        assertBlock(data, 1, 0, 0, "minecraft:dirt", 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "hello", "[]", "{}", "null", "{\"format\":\"gtnh-blueprint/1\"}", "{\"format\":\"gtnh-blueprint/2\",\"size\":[1,1,1]}",
        "{\"format\":\"gtnh-blueprint/1\",\"size\":[1,1,1],\"blocks\":[[1,0,0,\"minecraft:stone\",0]]}",
        "{\"format\":\"gtnh-blueprint/1\",\"size\":[1,1,1],\"blocks\":[[0,0,0]]}", "{\"format\":\"gtnh-blueprint/1\",\"size\":[0,1,1]}",
        "{\"format\":\"gtnh-blueprint/1\",\"size\":[60000,60000,60000]}"
    })
    void rejectsBadBlueprints(String text) {
        assertThrows(SchematicException.class, () -> SchematicReader.readBlueprint(text, MAX));
    }

    @Test
    void rejectsBadFiles() {
        // files that are cut off are left out, since Minecraft makes a crash report for those, which needs the game

        for (byte[] bad : new byte[][] {
            {}, { 1, 2, 3 }, { 0x1F, (byte) 0x8B, 0, 0, 0, 0, 0, 0, 0, 0, 0 }, "hello world".getBytes()
        }) {
            // anything else would be shown to the player as a problem with the disk
            assertThrows(SchematicException.class, () -> SchematicReader.readSchematic(bad, id -> null, MAX));
        }
    }

    @Test
    void rejectsBadBytes() throws IOException {
        byte[] good = readBlueprint().toBytes();

        assertThrows(IOException.class, () -> SchematicData.fromBytes(new byte[0], MAX));
        assertThrows(IOException.class, () -> SchematicData.fromBytes(new byte[] {
            1, 2, 3
        }, MAX));
        assertThrows(SchematicException.class, () -> SchematicData.fromBytes(good, 59));

        NBTTagCompound tag = CompressedStreamTools.readCompressed(new ByteArrayInputStream(good));
        tag.setByteArray("Blocks", new byte[3]);
        assertThrows(SchematicException.class, () -> SchematicData.fromBytes(CompressedStreamTools.compress(tag), MAX));
    }

    @Test
    void onlyKeepsKnownTileData() throws IOException {
        SchematicData data = new SchematicData(1, 1, 1, MAX);

        NBTTagCompound shape = new NBTTagCompound();
        shape.setString("BaseName", "minecraft:stone");
        shape.setString("Evil", "yes");

        assertTrue(data.setShape(0, shape));
        assertFalse(data.getShape(0).hasKey("Evil"));

        shape.setByte("side", (byte) 6);
        assertFalse(data.setShape(0, shape));

        assertFalse(data.addPart(0, "pr_redwire", "minecraft:stone", 0x10));
        assertFalse(data.addPart(0, "mcr_face", "minecraft:stone", 0x16));
        assertFalse(data.addPart(0, "mcr_face", "minecraft:stone", 0x05));
        assertTrue(data.addPart(0, "mcr_face", "minecraft:stone", 0x15));
    }

    @Test
    void roundTripIsStable() throws IOException {
        // the id is a hash, so reloading the same file must not make another copy
        assertArrayEquals(readBlueprint().toBytes(), readBlueprint().toBytes());
    }
}
