package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.io.File;
import java.io.IOException;
import java.lang.ref.SoftReference;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import net.minecraft.world.World;

import net.minecraftforge.common.DimensionManager;

import com.recursive_pineapple.matter_manipulator.GlobalMMConfig.BuildingConfig;
import com.recursive_pineapple.matter_manipulator.MMMod;
import com.recursive_pineapple.matter_manipulator.common.networking.Messages;

import org.jetbrains.annotations.Nullable;

/**
 * Keeps loaded schematics. The server stores them in the save, the client only has them in memory and asks the server
 * for the ones it doesn't have.
 */
public class SchematicStore {

    private SchematicStore() {}

    /** Limit for clients, which otherwise go by what the server accepts. */
    public static final long CLIENT_MAX_VOLUME = 1L << 26;

    private static final int CACHE_SIZE = 16;
    private static final long REQUEST_INTERVAL_MS = 10_000;

    /** Shared by the client and the server in singleplayer. Schematics are identified by hash and immutable. */
    private static final Map<String, SoftReference<Schematic>> CACHE = new LinkedHashMap<>(16, 0.75f, true) {

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, SoftReference<Schematic>> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    // client only
    /** By world, because another server may have them. */
    private static final Map<World, Set<String>> MISSING = new WeakHashMap<>();
    private static final Map<String, Long> LAST_REQUESTS = new HashMap<>();

    /** @return null if the schematic isn't available (yet) */
    @Nullable
    public static Schematic get(World world, String id) {
        if (!SchematicData.isValidId(id)) return null;

        Schematic schematic = getCached(id);

        if (schematic != null) return schematic;

        if (world.isRemote) {
            request(world, id);
            return null;
        }

        return load(id);
    }

    @Nullable
    private static Schematic getCached(String id) {
        synchronized (CACHE) {
            SoftReference<Schematic> ref = CACHE.get(id);

            return ref == null ? null : ref.get();
        }
    }

    public static void put(Schematic schematic) {
        synchronized (CACHE) {
            CACHE.put(schematic.id, new SoftReference<>(schematic));
        }
    }

    // #region Client

    private static void request(World world, String id) {
        long now = System.currentTimeMillis();

        if (MISSING.getOrDefault(world, Collections.emptySet()).contains(id)) return;
        if (now - LAST_REQUESTS.getOrDefault(id, 0L) < REQUEST_INTERVAL_MS) return;

        LAST_REQUESTS.put(id, now);

        // the server only sends the ones that the held manipulator uses
        Messages.RequestSchematic.sendToServer(new SchematicChunk(id, "", 0, 0, new byte[0]));
    }

    /** Called when the server doesn't have a schematic. */
    public static void setMissing(World world, String id) {
        MISSING.computeIfAbsent(world, w -> new HashSet<>()).add(id);
    }

    /** Called when the client gets a schematic. */
    public static void putClient(Schematic schematic) {
        MISSING.values().forEach(ids -> ids.remove(schematic.id));
        put(schematic);
    }

    // #endregion

    // #region Server

    @Nullable
    private static File getFolder() {
        File root = DimensionManager.getCurrentSaveRootDirectory();

        return root == null ? null : new File(root, "matter-manipulator/schematics");
    }

    @Nullable
    private static Schematic load(String id) {
        File folder = getFolder();

        if (folder == null) return null;

        File file = new File(folder, id + ".dat");

        if (!file.isFile()) return null;

        try {
            // it was already checked when it was uploaded, and the config may have been lowered since
            Schematic schematic = Schematic.fromBytes(id, Files.readAllBytes(file.toPath()), CLIENT_MAX_VOLUME);

            // for prune()
            file.setLastModified(System.currentTimeMillis());

            put(schematic);

            return schematic;
        } catch (IOException e) {
            MMMod.LOG.error("Could not load schematic {}", file, e);
            return null;
        }
    }

    public static void save(Schematic schematic) throws IOException {
        File folder = getFolder();

        if (folder == null) throw new IOException("No world is loaded");

        Files.createDirectories(folder.toPath());

        File file = new File(folder, schematic.id + ".dat");
        File temp = new File(folder, schematic.id + ".tmp");

        Files.write(temp.toPath(), schematic.bytes);
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);

        prune(folder, file);

        put(schematic);
    }

    /** Deletes the schematics that were unused for the longest when they take up too much space. */
    private static void prune(File folder, File keep) {
        File[] files = folder.listFiles((dir, name) -> name.endsWith(".dat"));

        if (files == null) return;

        long total = 0;
        for (File file : files)
            total += file.length();

        // reading the times once, since a comparator must not see them change
        Map<File, Long> times = new LinkedHashMap<>();
        for (File file : files)
            times.put(file, file.lastModified());

        Iterator<File> oldest = Arrays.stream(files).sorted(Comparator.comparing(times::get)).iterator();

        while (total > BuildingConfig.schematicStorageMiB * 1024L * 1024L && oldest.hasNext()) {
            File file = oldest.next();
            long length = file.length();

            if (!file.equals(keep) && file.delete()) total -= length;
        }
    }

    // #endregion
}
