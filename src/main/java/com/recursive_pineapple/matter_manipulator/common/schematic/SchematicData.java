package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import net.minecraftforge.common.util.Constants.NBT;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

/**
 * The blocks of a loaded schematic, by registry name. Every source format is converted to this, and it's what gets sent
 * to the server and stored in the save.
 * <p>
 * The only tile entities it keeps are the ones that decide what a block <i>is</i>: ArchitectureCraft shapes and Forge
 * Multipart microblocks. Those are rebuilt field by field because the server gets this data from the client, and
 * loading arbitrary tile entity NBT from a client would be unsafe.
 */
public class SchematicData {

    public static final String AIR = "minecraft:air";
    public static final String MULTIPART = "ForgeMultipart:block";
    public static final String SHAPE = "ArchitectureCraft:shape";
    public static final String SHAPE_GLOW = "ArchitectureCraft:shapeSE";
    /** Not a real block: something the player has to place by hand, so it has to be left alone. */
    public static final String MANUAL = "matter-manipulator:manual";
    public static final String SHAPE_TILE = "gcewing.shape";

    private static final int MAX_PARTS_PER_BLOCK = 64;
    private static final long TILE_NBT_ALLOWANCE = 32L << 20;

    /** Microblock types, and how many slots each has. */
    private static final Map<String, Integer> MICROBLOCK_SLOTS = new HashMap<>();

    static {
        MICROBLOCK_SLOTS.put("mcr_face", 6);
        MICROBLOCK_SLOTS.put("mcr_hllw", 6);
        MICROBLOCK_SLOTS.put("mcr_cnr", 8);
        MICROBLOCK_SLOTS.put("mcr_edge", 12);
        MICROBLOCK_SLOTS.put("mcr_post", 3);
    }

    public final int width, height, length;

    private final List<String> palette = new ArrayList<>();
    private final Map<String, Integer> paletteIds = new HashMap<>();
    private final short[] blocks;
    private final short[] metas;
    private final Int2ObjectMap<NBTTagCompound> shapes = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<NBTTagList> parts = new Int2ObjectOpenHashMap<>();

    /** The name stored in the file, or null. Not saved. */
    public String name;
    /** Tile entities whose contents or settings were dropped. Not saved. */
    public int droppedTiles;
    /** Machine blocks the blueprint lists as having to be placed by hand. Not saved. */
    public int machines;

    public SchematicData(int width, int height, int length, long maxVolume) throws SchematicException {
        long volume = (long) width * height * length;

        if (width <= 0 || height <= 0 || length <= 0 || width > 0xFFFF || height > 0xFFFF || length > 0xFFFF) {
            throw new SchematicException("mm.schematic.error.bad_size", width, height, length);
        }

        if (volume > maxVolume) { throw new SchematicException("mm.schematic.error.too_big", width, height, length, maxVolume); }

        this.width = width;
        this.height = height;
        this.length = length;
        this.blocks = new short[(int) volume];
        this.metas = new short[(int) volume];

        getPaletteId(AIR);
    }

    public int getVolume() {
        return blocks.length;
    }

    public boolean contains(int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < width && y < height && z < length;
    }

    /** The index used by .schematic files. */
    public int index(int x, int y, int z) {
        return (y * length + z) * width + x;
    }

    public List<String> getPalette() {
        return palette;
    }

    public int getPaletteId(int index) {
        return blocks[index] & 0xFFFF;
    }

    public String getBlockName(int index) {
        return palette.get(getPaletteId(index));
    }

    public int getMeta(int index) {
        return metas[index] & 0xFFFF;
    }

    /** The tile entity NBT of an ArchitectureCraft shape, or null. */
    public NBTTagCompound getShape(int index) {
        return shapes.get(index);
    }

    /** The microblocks ({id, material, shape}) in a block, or null. */
    public NBTTagList getParts(int index) {
        return parts.get(index);
    }

    private int getPaletteId(String blockName) throws SchematicException {
        Integer id = paletteIds.get(blockName);

        if (id == null) {
            id = palette.size();

            if (id > 0xFFFF) throw new SchematicException("mm.schematic.error.corrupt");

            palette.add(blockName);
            paletteIds.put(blockName, id);
        }

        return id;
    }

    public void setBlock(int index, String blockName, int meta) throws SchematicException {
        if (blockName.indexOf(':') < 0) blockName = "minecraft:" + blockName;

        blocks[index] = (short) getPaletteId(blockName);
        metas[index] = (short) meta;
    }

    /** Sets an ArchitectureCraft shape's data. The block itself has to be set separately. */
    public boolean setShape(int index, NBTTagCompound tile) {
        int side = tile.getByte("side"), turn = tile.getByte("turn");
        String base = tile.getString("BaseName");

        if (side < 0 || side >= 6 || turn < 0 || turn >= 4 || base.isEmpty()) return false;

        NBTTagCompound tag = new NBTTagCompound();

        tag.setString("id", SHAPE_TILE);
        tag.setInteger("Shape", tile.getInteger("Shape"));
        tag.setString("BaseName", base);
        tag.setInteger("BaseData", tile.getInteger("BaseData"));
        tag.setByte("side", (byte) side);
        tag.setByte("turn", (byte) turn);
        tag.setByte("offsetX", tile.getByte("offsetX"));
        tag.setInteger("Disconnected", tile.getInteger("Disconnected") & 0x3F);

        if (!tile.getString("Name2").isEmpty()) {
            tag.setString("Name2", tile.getString("Name2"));
            tag.setInteger("Data2", tile.getInteger("Data2"));
        }

        shapes.put(index, tag);

        return true;
    }

    /**
     * Adds a microblock, which also makes the block a multipart. Other kinds of parts (wires, gates, etc) aren't
     * supported.
     */
    public boolean addPart(int index, String type, String material, int shape) throws SchematicException {
        Integer slots = MICROBLOCK_SLOTS.get(type);
        int size = shape >> 4, slot = shape & 0xF;

        if (slots == null || slot >= slots || size < 1 || size > 7 || material.isEmpty()) return false;

        NBTTagList list = parts.get(index);

        if (list == null) {
            parts.put(index, list = new NBTTagList());
            setBlock(index, MULTIPART, 0);
        }

        if (list.tagCount() >= MAX_PARTS_PER_BLOCK) return false;

        NBTTagCompound tag = new NBTTagCompound();

        tag.setString("id", type);
        tag.setString("material", material);
        tag.setByte("shape", (byte) shape);

        list.appendTag(tag);

        return true;
    }

    // #region Serialization

    public byte[] toBytes() throws IOException {
        NBTTagCompound tag = new NBTTagCompound();

        tag.setInteger("Width", width);
        tag.setInteger("Height", height);
        tag.setInteger("Length", length);

        NBTTagList names = new NBTTagList();
        for (String blockName : palette)
            names.appendTag(new NBTTagString(blockName));
        tag.setTag("Palette", names);

        tag.setByteArray("Blocks", toByteArray(blocks));
        tag.setByteArray("Data", toByteArray(metas));

        tag.setTag("Shapes", saveTiles(shapes));

        Int2ObjectMap<NBTTagCompound> partTags = new Int2ObjectOpenHashMap<>();
        for (Int2ObjectMap.Entry<NBTTagList> e : parts.int2ObjectEntrySet()) {
            NBTTagCompound partTag = new NBTTagCompound();
            partTag.setTag("parts", e.getValue());
            partTags.put(e.getIntKey(), partTag);
        }
        tag.setTag("Parts", saveTiles(partTags));

        return CompressedStreamTools.compress(tag);
    }

    private static NBTTagList saveTiles(Int2ObjectMap<NBTTagCompound> tiles) {
        NBTTagList list = new NBTTagList();

        for (Int2ObjectMap.Entry<NBTTagCompound> e : tiles.int2ObjectEntrySet()) {
            NBTTagCompound entry = new NBTTagCompound();
            entry.setInteger("i", e.getIntKey());
            entry.setTag("t", e.getValue());
            list.appendTag(entry);
        }

        return list;
    }

    /** Reads what {@link #toBytes()} wrote. The bytes may come from a client, so everything is validated. */
    public static SchematicData fromBytes(byte[] bytes, long maxVolume) throws IOException {
        try {
            NBTTagCompound tag = CompressedStreamTools.func_152457_a(bytes, new NBTSizeTracker(maxVolume * 4 + TILE_NBT_ALLOWANCE));

            SchematicData data = new SchematicData(tag.getInteger("Width"), tag.getInteger("Height"), tag.getInteger("Length"), maxVolume);

            NBTTagList names = tag.getTagList("Palette", NBT.TAG_STRING);
            byte[] blocks = tag.getByteArray("Blocks"), metas = tag.getByteArray("Data");

            if (blocks.length != data.getVolume() * 2L || metas.length != data.getVolume() * 2L) { throw new SchematicException("mm.schematic.error.corrupt"); }

            for (int i = 0; i < data.getVolume(); i++) {
                int id = getShort(blocks, i);

                if (id != 0) data.setBlock(i, getName(names, id), getShort(metas, i));
            }

            NBTTagList shapes = tag.getTagList("Shapes", NBT.TAG_COMPOUND);
            for (int i = 0; i < shapes.tagCount(); i++) {
                NBTTagCompound entry = shapes.getCompoundTagAt(i);
                data.setShape(data.checkIndex(entry), entry.getCompoundTag("t"));
            }

            NBTTagList parts = tag.getTagList("Parts", NBT.TAG_COMPOUND);
            for (int i = 0; i < parts.tagCount(); i++) {
                NBTTagCompound entry = parts.getCompoundTagAt(i);
                data.addParts(data.checkIndex(entry), entry.getCompoundTag("t").getTagList("parts", NBT.TAG_COMPOUND));
            }

            return data;
        } catch (RuntimeException e) {
            // NBT throws these for bad types and for exceeding the size limit
            throw corrupt(e);
        }
    }

    static SchematicException corrupt(Throwable cause) {
        SchematicException e = new SchematicException("mm.schematic.error.corrupt");
        e.initCause(cause);
        return e;
    }

    private static String getName(NBTTagList names, int id) throws SchematicException {
        if (id >= names.tagCount()) throw new SchematicException("mm.schematic.error.corrupt");

        return names.getStringTagAt(id);
    }

    private int checkIndex(NBTTagCompound entry) throws SchematicException {
        int index = entry.getInteger("i");

        if (index < 0 || index >= getVolume()) throw new SchematicException("mm.schematic.error.corrupt");

        return index;
    }

    /** @return false if any part isn't supported */
    boolean addParts(int index, NBTTagList list) throws SchematicException {
        boolean all = true;

        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound part = list.getCompoundTagAt(i);

            all &= addPart(index, part.getString("id"), part.getString("material"), part.getByte("shape") & 0xFF);
        }

        return all;
    }

    private static byte[] toByteArray(short[] values) {
        byte[] out = new byte[values.length * 2];

        for (int i = 0; i < values.length; i++) {
            out[i * 2] = (byte) (values[i] >> 8);
            out[i * 2 + 1] = (byte) values[i];
        }

        return out;
    }

    private static int getShort(byte[] bytes, int i) {
        return (bytes[i * 2] & 0xFF) << 8 | bytes[i * 2 + 1] & 0xFF;
    }

    /** Schematics are identified by the hash of their bytes. */
    public static String getId(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);

            StringBuilder out = new StringBuilder();
            for (byte b : hash)
                out.append(String.format("%02x", b & 0xFF));

            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Ids are used as file names, so anything that isn't a hash must be rejected. */
    public static boolean isValidId(String id) {
        return id != null && id.matches("[0-9a-f]{64}");
    }

    // #endregion
}
