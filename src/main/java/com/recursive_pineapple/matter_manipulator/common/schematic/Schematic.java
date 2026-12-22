package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.block.BlockBed;
import net.minecraft.block.BlockDoor;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;

import cpw.mods.fml.common.registry.GameRegistry;

import com.recursive_pineapple.matter_manipulator.common.utils.Mods;

import org.jetbrains.annotations.Nullable;

/** A {@link SchematicData} with its block names looked up in this game's registry. Immutable. */
public class Schematic {

    public final String id;
    public final byte[] bytes;
    public final SchematicData data;

    private final Block[] palette;

    private Schematic(String id, byte[] bytes, SchematicData data) {
        this.id = id;
        this.bytes = bytes;
        this.data = data;

        List<String> names = data.getPalette();

        palette = new Block[names.size()];

        for (int i = 0; i < palette.length; i++) {
            Block block = isMachine(names.get(i)) ? null : findBlock(names.get(i));

            // copying can't place these: one half has no item, and the other breaks without it
            if (block instanceof BlockDoor || block instanceof BlockBed) block = null;

            palette[i] = block;
        }
    }

    public static Schematic fromData(SchematicData data) throws IOException {
        byte[] bytes = data.toBytes();

        return new Schematic(SchematicData.getId(bytes), bytes, data);
    }

    public static Schematic fromBytes(String id, byte[] bytes, long maxVolume) throws IOException {
        return new Schematic(id, bytes, SchematicData.fromBytes(bytes, maxVolume));
    }

    /** Blocks that are nothing without their tile entity, which schematics don't keep. */
    private static boolean isMachine(String name) {
        return "gregtech:gt.blockmachines".equals(name) || "appliedenergistics2:tile.BlockCableBus".equals(name);
    }

    @Nullable
    private static Block findBlock(String name) {
        int colon = name.indexOf(':');

        return colon <= 0 ? null : GameRegistry.findBlock(name.substring(0, colon), name.substring(colon + 1));
    }

    /** @return the block, or null when it can't be placed: it's missing from this game, or needs an unsupported tile. */
    @Nullable
    public Block getBlock(int index) {
        Block block = palette[data.getPaletteId(index)];

        if (block == null || block == Blocks.air) return block;

        return switch (data.getBlockName(index)) {
            case SchematicData.SHAPE, SchematicData.SHAPE_GLOW -> {
                NBTTagCompound shape = Mods.ArchitectureCraft.isModLoaded() ? data.getShape(index) : null;

                // ArchitectureCraft turns missing materials into planks
                yield shape != null && findBlock(shape.getString("BaseName")) != null ? block : null;
            }
            case SchematicData.MULTIPART -> Mods.ForgeMicroblocks.isModLoaded() && data.getParts(index) != null ? block : null;
            default -> block;
        };
    }

    /** What the player should know before loading a schematic. */
    public static class Summary {

        /** Excludes air. */
        public int blocks;
        public int skippedBlocks;
        public final Set<String> skippedNames = new LinkedHashSet<>();
    }

    public Summary summarize() {
        Summary summary = new Summary();

        for (int i = 0; i < data.getVolume(); i++) {
            Block block = getBlock(i);

            // the manual ones are shown separately
            if (block == Blocks.air || SchematicData.MANUAL.equals(data.getBlockName(i))) continue;

            if (block == null) {
                summary.skippedBlocks++;
                summary.skippedNames.add(data.getBlockName(i));
            } else {
                summary.blocks++;
            }
        }

        return summary;
    }
}
