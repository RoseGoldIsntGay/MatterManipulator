package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.zip.GZIPInputStream;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import net.minecraftforge.common.util.Constants.NBT;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Reads the formats a schematic can be loaded from. */
public class SchematicReader {

    public static final String BLUEPRINT_FORMAT = "gtnh-blueprint/1";

    private SchematicReader() {}

    // #region .schematic

    /**
     * Reads a .schematic file, as written by Schematica, WorldEdit and MCEdit.
     *
     * @param rawIds Gets the name of a numeric block id, for files that don't have a name mapping
     */
    public static SchematicData readSchematic(byte[] file, IntFunction<String> rawIds, long maxVolume) throws SchematicException {
        try {
            return readSchematic(readNBT(new ByteArrayInputStream(file)), rawIds, maxVolume);
        } catch (SchematicException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // it's all in memory, so this is always because of what's in the file
            throw SchematicData.corrupt(e);
        }
    }

    private static NBTTagCompound readNBT(InputStream in) throws IOException {
        BufferedInputStream buffered = new BufferedInputStream(in);

        buffered.mark(2);
        boolean gzip = buffered.read() == 0x1F && buffered.read() == 0x8B;
        buffered.reset();

        InputStream raw = gzip ? new BufferedInputStream(new GZIPInputStream(buffered)) : buffered;

        return CompressedStreamTools.read(new DataInputStream(raw));
    }

    private static SchematicData readSchematic(NBTTagCompound tag, IntFunction<String> rawIds, long maxVolume) throws IOException {
        if (!tag.hasKey("Blocks", NBT.TAG_BYTE_ARRAY) || !tag.hasKey("Data", NBT.TAG_BYTE_ARRAY)) {
            throw new SchematicException("mm.schematic.error.not_a_schematic");
        }

        SchematicData data = new SchematicData(
            tag.getShort("Width") & 0xFFFF,
            tag.getShort("Height") & 0xFFFF,
            tag.getShort("Length") & 0xFFFF,
            maxVolume
        );

        byte[] blocks = tag.getByteArray("Blocks");
        byte[] metas = tag.getByteArray("Data");

        if (blocks.length != data.getVolume() || metas.length != data.getVolume()) { throw new SchematicException("mm.schematic.error.corrupt"); }

        byte[] highIds = tag.getByteArray(tag.hasKey("AddBlocks") ? "AddBlocks" : "Add");
        // metadata over 15 (EndlessIDs), from Schematica and WorldEdit respectively
        byte[] highMetas = tag.getByteArray(tag.hasKey("SchematicaDataHigh") ? "SchematicaDataHigh" : "AddData");

        boolean highNibbleFirst = tag.hasKey("SchematicaMapping");
        Map<Integer, String> names = readMapping(tag);

        for (int i = 0; i < blocks.length; i++) {
            int id = blocks[i] & 0xFF;

            if (highIds.length == blocks.length && (blocks.length > 1 || tag.hasKey("Add"))) {
                id |= (highIds[i] & 0xFF) << 8;
            } else if (i >> 1 < highIds.length) {
                // two blocks per byte: Schematica puts the first one in the high nibble, MCEdit and WorldEdit in the low one
                id |= (highIds[i >> 1] >> ((i & 1) == 0 == highNibbleFirst ? 4 : 0) & 0xF) << 8;
            }

            String name = names != null ? names.get(id) : id == 0 ? SchematicData.AIR : rawIds.apply(id);

            if (name == null) name = "unknown:" + id;

            if (SchematicData.AIR.equals(name)) continue;

            int meta = metas[i] & 0xFF;
            if (highMetas.length == blocks.length) meta |= (highMetas[i] & 0xFF) << 8;

            data.setBlock(i, name, meta);
        }

        NBTTagList tiles = tag.getTagList("TileEntities", NBT.TAG_COMPOUND);

        for (int i = 0; i < tiles.tagCount(); i++) {
            NBTTagCompound tile = tiles.getCompoundTagAt(i);
            int x = tile.getInteger("x"), y = tile.getInteger("y"), z = tile.getInteger("z");

            if (!data.contains(x, y, z)) continue;

            int index = data.index(x, y, z);

            boolean kept = switch (tile.getString("id")) {
                case SchematicData.SHAPE_TILE -> data.setShape(index, tile);
                case "savedMultipart" -> data.addParts(index, tile.getTagList("parts", NBT.TAG_COMPOUND));
                default -> false;
            };

            if (!kept) data.droppedTiles++;
        }

        return data;
    }

    /** Block ids are local to the file when it has a mapping. */
    private static Map<Integer, String> readMapping(NBTTagCompound tag) {
        String key = tag.hasKey("SchematicaMapping", NBT.TAG_COMPOUND) ? "SchematicaMapping" : "BlockMapping";

        if (!tag.hasKey(key, NBT.TAG_COMPOUND)) return null;

        NBTTagCompound mapping = tag.getCompoundTag(key);
        Map<Integer, String> names = new HashMap<>();

        for (String name : mapping.func_150296_c()) {
            names.put(mapping.getInteger(name) & 0xFFFF, name);
        }

        names.putIfAbsent(0, SchematicData.AIR);

        return names;
    }

    // #endregion

    // #region Blueprint

    /** Reads what gtnh-blueprint's 'Copy blueprint' button puts in the clipboard. */
    public static SchematicData readBlueprint(String text, long maxVolume) throws SchematicException {
        try {
            JsonElement root = new JsonParser().parse(text);

            if (!root.isJsonObject() || !root.getAsJsonObject().has("format")) { throw new SchematicException("mm.schematic.error.not_a_blueprint"); }

            String format = root.getAsJsonObject().get("format").getAsString();

            if (!BLUEPRINT_FORMAT.equals(format)) { throw new SchematicException("mm.schematic.error.blueprint_version", format); }

            return readBlueprint(root.getAsJsonObject(), maxVolume);
        } catch (RuntimeException e) {
            // Gson throws several kinds of these for bad syntax and wrong types
            SchematicException e2 = new SchematicException("mm.schematic.error.not_a_blueprint");
            e2.initCause(e);
            throw e2;
        }
    }

    private static SchematicData readBlueprint(JsonObject root, long maxVolume) throws SchematicException {
        JsonArray size = root.getAsJsonArray("size");

        SchematicData data = new SchematicData(size.get(0).getAsInt(), size.get(1).getAsInt(), size.get(2).getAsInt(), maxVolume);

        if (root.has("name")) data.name = root.get("name").getAsString();

        for (JsonElement e : getArray(root, "blocks")) {
            JsonArray block = e.getAsJsonArray();

            data.setBlock(getIndex(data, block), block.get(3).getAsString(), block.get(4).getAsInt());
        }

        for (JsonElement e : getArray(root, "shapes")) {
            JsonArray shape = e.getAsJsonArray();

            if (!data.setShape(getIndex(data, shape), readShape(shape.get(3).getAsJsonObject()))) data.droppedTiles++;
        }

        for (JsonElement e : getArray(root, "parts")) {
            JsonArray block = e.getAsJsonArray();
            int index = getIndex(data, block);
            boolean kept = true;

            for (JsonElement e2 : block.get(3).getAsJsonArray()) {
                JsonArray part = e2.getAsJsonArray();

                kept &= data.addPart(index, part.get(0).getAsString(), part.get(1).getAsString(), part.get(2).getAsInt());
            }

            if (!kept) data.droppedTiles++;
        }

        for (JsonElement e : getArray(root, "machines")) {
            // these must not count as air, or pasting again would remove the machine that was placed there
            data.setBlock(getIndex(data, e.getAsJsonArray()), SchematicData.MANUAL, 0);
            data.machines++;
        }

        return data;
    }

    private static NBTTagCompound readShape(JsonObject shape) {
        NBTTagCompound tag = new NBTTagCompound();

        for (Map.Entry<String, JsonElement> e : shape.entrySet()) {
            String key = e.getKey();

            switch (key) {
                case "BaseName", "Name2" -> tag.setString(key, e.getValue().getAsString());
                case "Shape", "BaseData", "Data2", "Disconnected" -> tag.setInteger(key, e.getValue().getAsInt());
                case "side", "turn", "offsetX" -> tag.setByte(key, (byte) e.getValue().getAsInt());
                default -> {}
            }
        }

        return tag;
    }

    /** The optional lists are left out of the json when they're empty. */
    private static JsonArray getArray(JsonObject root, String key) {
        return root.has(key) ? root.getAsJsonArray(key) : new JsonArray();
    }

    private static int getIndex(SchematicData data, JsonArray entry) throws SchematicException {
        int x = entry.get(0).getAsInt(), y = entry.get(1).getAsInt(), z = entry.get(2).getAsInt();

        if (!data.contains(x, y, z)) throw new SchematicException("mm.schematic.error.corrupt");

        return data.index(x, y, z);
    }

    // #endregion
}
