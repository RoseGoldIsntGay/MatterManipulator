package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.util.Arrays;
import java.util.function.Consumer;

/** A piece of a schematic that's being sent, since packets to the server can't be larger than 32 KiB. */
public class SchematicChunk {

    /**
     * Forge sends the whole backing array of a packet's buffer, which doubles in size as it's filled. Together with the
     * header this must stay under 16 KiB, because the next size is over the limit.
     */
    public static final int CHUNK_SIZE = 15_000;
    public static final int MAX_NAME_LENGTH = 64;

    public final String id, name;
    /** The total is 0 when the schematic doesn't exist. */
    public final int index, total;
    public final byte[] bytes;

    public SchematicChunk(String id, String name, int index, int total, byte[] bytes) {
        this.id = id;
        this.name = name;
        this.index = index;
        this.total = total;
        this.bytes = bytes;
    }

    public static void split(Schematic schematic, String name, Consumer<SchematicChunk> out) {
        byte[] bytes = schematic.bytes;
        int total = (bytes.length + CHUNK_SIZE - 1) / CHUNK_SIZE;

        for (int i = 0; i < total; i++) {
            byte[] part = Arrays.copyOfRange(bytes, i * CHUNK_SIZE, Math.min(bytes.length, (i + 1) * CHUNK_SIZE));

            out.accept(new SchematicChunk(schematic.id, name, i, total, part));
        }
    }

    @Override
    public String toString() {
        return "SchematicChunk [id=" + id + ", name=" + name + ", index=" + index + ", total=" + total + "]";
    }
}
