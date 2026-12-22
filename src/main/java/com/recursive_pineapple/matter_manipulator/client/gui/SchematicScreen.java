package com.recursive_pineapple.matter_manipulator.client.gui;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiSlot;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.EnumChatFormatting;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

import com.recursive_pineapple.matter_manipulator.MMMod;
import com.recursive_pineapple.matter_manipulator.common.networking.Messages;
import com.recursive_pineapple.matter_manipulator.common.schematic.Schematic;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicChunk;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicData;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicException;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicReader;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicRef;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicStore;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicTransfers;

import org.lwjgl.input.Keyboard;

/** Loads a schematic from this computer, or from a pasted blueprint, into the held manipulator. */
@SideOnly(Side.CLIENT)
public class SchematicScreen extends GuiScreen {

    private static final int LOAD = 0, UNLOAD = 1, OPEN_FOLDER = 2, CANCEL = 3;
    private static final int LIST_TOP = 32, FOOTER_HEIGHT = 124;
    private static final int MAX_FOLDER_DEPTH = 8;

    private final SchematicRef loaded;
    private final File folder;
    private final List<File> files = new ArrayList<>();

    private FileList list;
    private GuiTextField blueprintField;
    private GuiButton loadButton;

    private int selectedFile = -1;
    private String blueprint = "";

    /** What the load button will load, or null. */
    private Schematic schematic;
    private String schematicName;
    private final List<String> status = new ArrayList<>();

    private SchematicScreen(SchematicRef loaded) {
        this.loaded = loaded;
        this.folder = new File(Minecraft.getMinecraft().mcDataDir, "schematics");
    }

    /** @param loaded The schematic that's in the manipulator, or null */
    public static void open(SchematicRef loaded) {
        Minecraft.getMinecraft().displayGuiScreen(new SchematicScreen(loaded));
    }

    // #region Gui

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);

        // keep the selection when the window is resized
        File selected = selectedFile == -1 ? null : files.get(selectedFile);

        files.clear();
        findFiles(folder, 0);
        files.sort(Comparator.comparing(this::getPath, String.CASE_INSENSITIVE_ORDER));
        selectedFile = files.indexOf(selected);

        list = new FileList();

        int y = height - FOOTER_HEIGHT;

        blueprintField = new GuiTextField(fontRendererObj, width / 2 - 153, y + 18, 306, 16);
        // the default of 32 is far too short for a blueprint
        blueprintField.setMaxStringLength(Integer.MAX_VALUE);
        blueprintField.setText(blueprint);

        int left = width / 2 - 154;

        buttonList.clear();
        buttonList.add(loadButton = new GuiButton(LOAD, left, height - 26, 74, 20, I18n.format("mm.schematic.load")));
        GuiButton unloadButton = new GuiButton(UNLOAD, left + 78, height - 26, 74, 20, I18n.format("mm.schematic.unload"));
        buttonList.add(unloadButton);
        buttonList.add(new GuiButton(OPEN_FOLDER, left + 156, height - 26, 74, 20, I18n.format("mm.schematic.open_folder")));
        buttonList.add(new GuiButton(CANCEL, left + 234, height - 26, 74, 20, I18n.format("gui.cancel")));

        loadButton.enabled = schematic != null;
        unloadButton.enabled = loaded != null;
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void updateScreen() {
        blueprintField.updateCursorCounter();
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            super.keyTyped(typedChar, keyCode);
            return;
        }

        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            load();
            return;
        }

        // there's nothing else to paste into
        if (isCtrlKeyDown() && keyCode == Keyboard.KEY_V) blueprintField.setFocused(true);

        if (blueprintField.textboxKeyTyped(typedChar, keyCode)) onBlueprintEdited();
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int button) {
        super.mouseClicked(mouseX, mouseY, button);
        blueprintField.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        switch (button.id) {
            case LOAD -> load();
            case UNLOAD -> {
                Messages.ClearSchematic.sendToServer();
                mc.displayGuiScreen(null);
            }
            case OPEN_FOLDER -> openFolder();
            case CANCEL -> mc.displayGuiScreen(null);
            default -> list.actionPerformed(button);
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        list.drawScreen(mouseX, mouseY, partialTicks);

        drawCenteredString(fontRendererObj, I18n.format("mm.schematic.title"), width / 2, 8, 0xFFFFFF);

        if (loaded != null) {
            drawCenteredString(fontRendererObj, I18n.format("mm.schematic.loaded", loaded), width / 2, 19, 0xA0A0A0);
        }

        if (files.isEmpty()) {
            String text = I18n.format("mm.schematic.no_files", folder.getAbsoluteFile().toPath().normalize());
            fontRendererObj.drawSplitString(text, width / 2 - 153, LIST_TOP + 8, 306, 0xA0A0A0);
        }

        int y = height - FOOTER_HEIGHT;

        drawString(fontRendererObj, I18n.format("mm.schematic.blueprint"), width / 2 - 153, y + 6, 0xA0A0A0);
        blueprintField.drawTextBox();

        y += 40;

        for (String line : status) {
            drawString(fontRendererObj, fontRendererObj.trimStringToWidth(line, width - 8), Math.max(4, width / 2 - 153), y, 0xFFFFFF);
            y += 11;
        }

        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    private class FileList extends GuiSlot {

        FileList() {
            super(SchematicScreen.this.mc, SchematicScreen.this.width, SchematicScreen.this.height, LIST_TOP, SchematicScreen.this.height - FOOTER_HEIGHT, 14);
        }

        @Override
        protected int getSize() {
            return files.size();
        }

        @Override
        protected void elementClicked(int index, boolean doubleClick, int mouseX, int mouseY) {
            if (index != selectedFile) selectFile(index);
            if (doubleClick) load();
        }

        @Override
        protected boolean isSelected(int index) {
            return index == selectedFile;
        }

        @Override
        public int getListWidth() {
            return 300;
        }

        @Override
        protected int getScrollBarX() {
            return width / 2 + 156;
        }

        @Override
        protected void drawBackground() {
            drawDefaultBackground();
        }

        @Override
        protected void drawSlot(int index, int x, int y, int slotHeight, Tessellator tessellator, int mouseX, int mouseY) {
            drawString(fontRendererObj, fontRendererObj.trimStringToWidth(getPath(files.get(index)), getListWidth() - 8), x + 2, y + 1, 0xFFFFFF);
        }
    }

    // #endregion

    // #region Files

    private void findFiles(File dir, int depth) {
        File[] children = dir.listFiles();

        if (children == null) return;

        for (File file : children) {
            if (file.isDirectory()) {
                if (depth < MAX_FOLDER_DEPTH) findFiles(file, depth + 1);
            } else if (file.getName().toLowerCase().endsWith(".schematic")) {
                files.add(file);
            }
        }
    }

    /** The path shown to the player. */
    private String getPath(File file) {
        return folder.toPath().relativize(file.toPath()).toString().replace('\\', '/');
    }

    private void openFolder() {
        try {
            Files.createDirectories(folder.toPath());
            Desktop.getDesktop().open(folder.getAbsoluteFile());
        } catch (Exception e) {
            MMMod.LOG.error("Could not open {}", folder, e);
        }
    }

    // #endregion

    // #region Loading

    private interface Reader {

        SchematicData read() throws IOException;
    }

    private void selectFile(int index) {
        selectedFile = index;
        blueprint = "";
        blueprintField.setText("");

        File file = files.get(index);
        String name = file.getName();

        read(name.substring(0, name.length() - ".schematic".length()), () -> {
            byte[] bytes = Files.readAllBytes(file.toPath());

            return SchematicReader.readSchematic(bytes, SchematicScreen::getBlockName, SchematicStore.CLIENT_MAX_VOLUME);
        });
    }

    private void onBlueprintEdited() {
        // moving the cursor counts as typing
        if (blueprintField.getText().equals(blueprint)) return;

        blueprint = blueprintField.getText();
        selectedFile = -1;

        if (blueprint.trim().isEmpty()) {
            schematic = null;
            status.clear();
            loadButton.enabled = false;
            return;
        }

        read(I18n.format("mm.schematic.default_name"), () -> SchematicReader.readBlueprint(blueprint, SchematicStore.CLIENT_MAX_VOLUME));
    }

    private static String getBlockName(int id) {
        Block block = Block.getBlockById(id);

        return block == null ? null : Block.blockRegistry.getNameForObject(block);
    }

    private void read(String defaultName, Reader reader) {
        schematic = null;
        status.clear();

        try {
            SchematicData data = reader.read();

            schematic = Schematic.fromData(data);
            schematicName = data.name == null || data.name.trim().isEmpty() ? defaultName : data.name;

            describe(data, schematic.summarize());
        } catch (SchematicException e) {
            status.add(EnumChatFormatting.RED + I18n.format(e.key, e.args));
        } catch (IOException e) {
            MMMod.LOG.error("Could not read schematic", e);
            status.add(EnumChatFormatting.RED + I18n.format("mm.schematic.error.could_not_read", e.getMessage()));
        }

        loadButton.enabled = schematic != null;
    }

    private void describe(SchematicData data, Schematic.Summary summary) {
        status.add(I18n.format("mm.schematic.summary", schematicName, data.width, data.height, data.length, summary.blocks));

        if (summary.skippedBlocks > 0) {
            String names = String.join(", ", summary.skippedNames);
            status.add(EnumChatFormatting.YELLOW + I18n.format("mm.schematic.skipped", summary.skippedBlocks, names));
        }

        if (data.machines > 0) status.add(EnumChatFormatting.YELLOW + I18n.format("mm.schematic.machines", data.machines));

        if (data.droppedTiles > 0) {
            status.add(EnumChatFormatting.YELLOW + I18n.format("mm.schematic.dropped_tiles", data.droppedTiles));
        }
    }

    private void load() {
        if (schematic == null) return;

        String name = schematicName;

        if (name.length() > SchematicChunk.MAX_NAME_LENGTH) name = name.substring(0, SchematicChunk.MAX_NAME_LENGTH);

        SchematicTransfers.upload(schematic, name);
        mc.displayGuiScreen(null);
    }

    // #endregion
}
