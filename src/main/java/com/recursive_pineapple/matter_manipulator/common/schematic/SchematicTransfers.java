package com.recursive_pineapple.matter_manipulator.common.schematic;

import static com.recursive_pineapple.matter_manipulator.common.utils.MMUtils.sendErrorToPlayer;
import static com.recursive_pineapple.matter_manipulator.common.utils.MMUtils.sendInfoToPlayer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;

import com.recursive_pineapple.matter_manipulator.GlobalMMConfig.BuildingConfig;
import com.recursive_pineapple.matter_manipulator.MMMod;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.ItemMatterManipulator;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.PendingAction;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.PlaceMode;
import com.recursive_pineapple.matter_manipulator.common.networking.Messages;

import org.jetbrains.annotations.Nullable;

/** Sends schematics between the client and the server. */
public class SchematicTransfers {

    private SchematicTransfers() {}

    private static final long SEND_COOLDOWN_MS = 5_000;

    // Only used on the server thread. A rejected upload is removed, so that the rest of its chunks are ignored.
    private static final Map<EntityPlayer, Assembler> UPLOADS = new WeakHashMap<>();
    /** When each schematic was last sent to a player. */
    private static final Map<EntityPlayer, Map<String, Long>> LAST_SENT = new WeakHashMap<>();

    // client only
    private static Assembler download;

    /** Puts chunks back together. They always arrive in order. */
    private static class Assembler {

        private final String id;
        private final int total;
        private int next;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        Assembler(SchematicChunk first) {
            this.id = first.id;
            this.total = first.total;
        }

        /** @return the schematic's bytes if this was the last chunk, otherwise null */
        @Nullable
        byte[] add(SchematicChunk chunk) throws SchematicException {
            if (!chunk.id.equals(id) || chunk.index != next || chunk.total != total || chunk.bytes.length > SchematicChunk.CHUNK_SIZE) {
                throw new SchematicException("mm.schematic.error.corrupt");
            }

            bytes.write(chunk.bytes, 0, chunk.bytes.length);
            next++;

            if (next < total) return null;

            byte[] out = bytes.toByteArray();

            if (!SchematicData.getId(out).equals(id)) throw new SchematicException("mm.schematic.error.corrupt");

            return out;
        }
    }

    // #region Server

    /** Handles a schematic that a player is loading into their held manipulator. */
    public static void onUpload(EntityPlayer player, SchematicChunk chunk) {
        if (chunk.index == 0) UPLOADS.put(player, new Assembler(chunk));

        Assembler upload = UPLOADS.get(player);

        if (upload == null) return;

        try {
            if (chunk.index == 0) checkUpload(player, chunk);

            byte[] bytes = upload.add(chunk);

            if (bytes == null) return;

            UPLOADS.remove(player);

            finishUpload(player, chunk, bytes);
        } catch (SchematicException e) {
            UPLOADS.remove(player);
            sendErrorToPlayer(player, e.key, e.args);
        } catch (IOException e) {
            UPLOADS.remove(player);
            MMMod.LOG.error("Could not save a schematic uploaded by {}", player.getCommandSenderName(), e);
            sendErrorToPlayer(player, "mm.schematic.error.could_not_save");
        }
    }

    private static void checkUpload(EntityPlayer player, SchematicChunk chunk) throws SchematicException {
        getCopyingState(player);

        long maxBytes = BuildingConfig.maxSchematicKiB * 1024L;

        if (!SchematicData.isValidId(chunk.id) || chunk.total <= 0) throw new SchematicException("mm.schematic.error.corrupt");

        if ((chunk.total - 1L) * SchematicChunk.CHUNK_SIZE > maxBytes) {
            throw new SchematicException("mm.schematic.error.too_many_bytes", BuildingConfig.maxSchematicKiB);
        }
    }

    private static MMState getCopyingState(EntityPlayer player) throws SchematicException {
        ItemStack held = player.inventory.getCurrentItem();

        if (held != null && held.getItem() instanceof ItemMatterManipulator) {
            MMState state = ItemMatterManipulator.getState(held);

            if (state.hasCap(ItemMatterManipulator.ALLOW_COPYING)) return state;
        }

        throw new SchematicException("mm.schematic.error.no_manipulator");
    }

    private static void finishUpload(EntityPlayer player, SchematicChunk chunk, byte[] bytes) throws IOException {
        MMState state = getCopyingState(player);

        Schematic schematic = Schematic.fromBytes(chunk.id, bytes, BuildingConfig.maxSchematicVolume);

        SchematicStore.save(schematic);

        String name = chunk.name.length() > SchematicChunk.MAX_NAME_LENGTH ? chunk.name.substring(0, SchematicChunk.MAX_NAME_LENGTH) : chunk.name;

        SchematicRef previous = state.config.schematic, loaded = new SchematicRef(name, schematic);

        state.config.placeMode = PlaceMode.SCHEMATIC;
        state.config.cropStart = null;

        // a new version of what was just pasted most likely goes in the same place
        if (previous != null && previous.name.equals(name) && state.config.getPlacement() != null) {
            state.config.action = null;
            state.config.replaceSchematic(loaded.withCropOf(previous));

            ItemMatterManipulator.setState(player.inventory.getCurrentItem(), state);

            sendInfoToPlayer(player, "mm.info.schematic_updated", state.config.schematic.toString(), state.config.coordC.toString());
            return;
        }

        state.config.schematic = loaded;
        state.config.coordC = null;
        state.config.coordAOffset = null;
        state.config.coordBOffset = null;
        state.config.coordCOffset = null;
        // it's in multiples of the previous region
        state.config.arraySpan = null;
        state.config.action = PendingAction.MARK_PASTE;

        ItemMatterManipulator.setState(player.inventory.getCurrentItem(), state);

        sendInfoToPlayer(player, "mm.info.schematic_loaded", state.config.schematic.toString());
    }

    /** Called when everything in a schematic was pasted. */
    public static void onPasteFinished(ItemStack stack, MMState pasted) {
        // the player may have changed its settings since
        MMState state = ItemMatterManipulator.getState(stack);

        for (SchematicPlacement placement : state.config.placements) {
            if (placement.isAt(pasted.config.getSchematicOrigin(), pasted.config.transform, pasted.config.arraySpan)) {
                placement.finish(pasted.config.schematic);
                ItemMatterManipulator.setState(stack, state);
                return;
            }
        }
    }

    /** Gets a schematic that the held manipulator uses, so that players can't download the ones of others. */
    @Nullable
    private static SchematicRef findRef(EntityPlayer player, String id) {
        try {
            MMState state = getCopyingState(player);

            if (state.config.schematic != null && id.equals(state.config.schematic.id)) return state.config.schematic;

            for (SchematicPlacement placement : state.config.placements) {
                if (placement.latest != null && id.equals(placement.latest.id)) return placement.latest;

                for (SchematicRef version : placement.versions) {
                    if (id.equals(version.id)) return version;
                }
            }
        } catch (SchematicException e) {
            // they switched to another item
        }

        return null;
    }

    /** Sends one of the held manipulator's schematics to a client that doesn't have it. */
    public static void onRequest(EntityPlayer player, SchematicChunk request) {
        if (!SchematicData.isValidId(request.id)) return;

        SchematicRef ref = findRef(player, request.id);

        if (ref == null) return;

        long now = System.currentTimeMillis();
        Map<String, Long> lastSent = LAST_SENT.computeIfAbsent(player, p -> new HashMap<>());

        if (now - lastSent.getOrDefault(ref.id, 0L) < SEND_COOLDOWN_MS) return;

        lastSent.put(ref.id, now);

        Schematic schematic = SchematicStore.get(player.worldObj, ref.id);

        if (schematic == null) {
            // the paste still works without the earlier versions
            SchematicRef loaded = ItemMatterManipulator.getState(player.inventory.getCurrentItem()).config.schematic;

            if (loaded != null && loaded.id.equals(ref.id)) {
                sendErrorToPlayer(player, "mm.schematic.error.missing", ref.name);
            }

            Messages.SchematicDownload.sendToPlayer((EntityPlayerMP) player, new SchematicChunk(ref.id, "", 0, 0, new byte[0]));
            return;
        }

        SchematicChunk.split(schematic, "", chunk -> Messages.SchematicDownload.sendToPlayer((EntityPlayerMP) player, chunk));
    }

    // #endregion

    // #region Client

    public static void upload(Schematic schematic, String name) {
        // the preview can use it right away
        SchematicStore.putClient(schematic);

        SchematicChunk.split(schematic, name, Messages.SchematicUpload::sendToServer);
    }

    /** @return true when a schematic was completed */
    public static boolean onDownload(EntityPlayer player, SchematicChunk chunk) {
        if (chunk.total == 0) {
            SchematicStore.setMissing(player.worldObj, chunk.id);
            return false;
        }

        if (chunk.index == 0) download = new Assembler(chunk);

        if (download == null) return false;

        try {
            byte[] bytes = download.add(chunk);

            if (bytes == null) return false;

            download = null;
            SchematicStore.putClient(Schematic.fromBytes(chunk.id, bytes, SchematicStore.CLIENT_MAX_VOLUME));

            return true;
        } catch (IOException e) {
            MMMod.LOG.error("Could not download a schematic from the server", e);
            download = null;
            return false;
        }
    }

    // #endregion
}
