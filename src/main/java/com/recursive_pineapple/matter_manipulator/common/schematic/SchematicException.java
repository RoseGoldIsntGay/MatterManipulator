package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.io.IOException;

import net.minecraft.util.ChatComponentTranslation;

/** A schematic that can't be loaded. The message is a lang key, so that either side can translate it. */
public class SchematicException extends IOException {

    public final String key;
    public final Object[] args;

    public SchematicException(String key, Object... args) {
        super(key);
        this.key = key;
        this.args = args;
    }

    public ChatComponentTranslation toChat() {
        return new ChatComponentTranslation(key, args);
    }
}
