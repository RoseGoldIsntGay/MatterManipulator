package com.recursive_pineapple.matter_manipulator.common.schematic;

import static com.recursive_pineapple.matter_manipulator.common.utils.MMUtils.sendErrorToPlayer;
import static com.recursive_pineapple.matter_manipulator.common.utils.MMUtils.sendInfoToPlayer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
    private static final Map<EntityPlayer, Long> LAST_SENT = new WeakHashMap<>();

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

        state.config.schematic = new SchematicRef(name, schematic);
        state.config.placeMode = PlaceMode.COPYING;
        state.config.coordA = null;
        state.config.coordB = null;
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

    /** Sends the held manipulator's schematic to a client that doesn't have it. */
    public static void onRequest(EntityPlayer player, MMState state) {
        SchematicRef ref = state.config.schematic;

        if (ref == null || !SchematicData.isValidId(ref.id)) return;

        long now = System.currentTimeMillis();
        Long last = LAST_SENT.get(player);

        if (last != null && now - last < SEND_COOLDOWN_MS) return;

        LAST_SENT.put(player, now);

        Schematic schematic = SchematicStore.get(player.worldObj, ref.id);

        if (schematic == null) {
            sendErrorToPlayer(player, "mm.schematic.error.missing", ref.name);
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
