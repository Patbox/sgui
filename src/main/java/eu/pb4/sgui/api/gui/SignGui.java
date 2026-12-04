package eu.pb4.sgui.api.gui;

import eu.pb4.sgui.api.containerwrappers.FakeMenu;
import eu.pb4.sgui.impl.virtual.sign.VirtualSignBlockEntity;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;
import org.jetbrains.annotations.ApiStatus;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Sign Gui Implementation
 * <p>
 * The Vanilla sign GUI does not use a {@link net.minecraft.world.inventory.AbstractContainerMenu} and thus
 * it gets its data directly from a block in the world. Due to this, before opening the
 * screen the server must send a fake 'ghost' sign block to the player which contains the data
 * we want the sign to show. We send the block at the players location at max world height
 * so it hopefully goes unnoticed. The fake block is removed when the GUI is closed.
 * This also means in order to refresh the data on the sign, we must close and re-open the GUI,
 * as only handled screens have property support.
 * On the server side however, this sign GUI uses a custom {@link FakeMenu} so the server
 * can manage and trigger methods like onTIck, onClose, ect.
 * <p>
 * SignGui has lots of deprecated methods which have no function, mainly due to the lack of
 * item slots and a client ScreenHandler.
 */
public class SignGui implements GuiLike {

    protected final VirtualSignBlockEntity signEntity;
    protected BlockState type = Blocks.OAK_SIGN.defaultBlockState();
    protected boolean autoUpdate = true;

    protected List<Integer> sendLineUpdate = new ArrayList<>(4);
    protected final ServerPlayer player;
    protected boolean open = false;
    protected boolean reOpen = false;
    protected FakeMenu containerMenu;
    private final Component[] texts = new Component[4];

    /**
     * Constructs a new SignGui for the provided player
     *
     * @param player the player to serve this gui to
     */
    public SignGui(ServerPlayer player)  {
        this.player = player;
        this.signEntity = new VirtualSignBlockEntity(player.level(), new BlockPos(player.blockPosition().getX(), Math.clamp(player.blockPosition().getY() + 5, player.level().getMinY(), player.level().getMaxY()), player.blockPosition().getZ()), Blocks.OAK_SIGN.defaultBlockState());
    }

    /**
     * Sets a line of {@link Component} on the sign.
     *
     * @param line the line index, from 0
     * @param text the Text for the line, note that all formatting is stripped when the player closes the sign
     */
    public void setLine(int line, Component text) {
        this.signEntity.updateText(signText -> signText.asMutable().setLine(line, text).asImmutable(), SignTextSlot.FRONT);
        this.sendLineUpdate.add(line);
        this.texts[line] = text;

        if (this.open & this.autoUpdate) {
            this.updateSign();
        }
    }

    /**
     * Returns the {@link Component} from a line on the sign.
     *
     * @param line the line number
     * @return the text on the line
     */
    public Component getLine(int line) {
        return this.texts[line];
    }

    /**
     * Sets default color for the sign text.
     *
     * @param color the default sign color
     */
    public void setColor(DyeColor color) {
        this.signEntity.updateText(signText -> signText.asMutable().setColor(color).asImmutable(), SignTextSlot.FRONT);

        if (this.open && this.autoUpdate) {
            this.updateSign();
        }
    }

    /**
     * Sets the block model used for the sign background.
     *
     * @param type a block in the {@link BlockTags#SIGNS} tag
     */
    public void setSignType(Block type) {
        if (!(type instanceof SignBlock)) {
            throw new IllegalArgumentException("The type must be a sign");
        }

        this.type = type.defaultBlockState();

        if (this.open && this.autoUpdate) {
            this.updateSign();
        }
    }

    /**
     * Sends sign updates to the player. <br>
     * This requires closing and reopening the gui, causing a flicker.
     */
    public void updateSign() {
        if (this.player.containerMenu == this.containerMenu) {
            this.reOpen = true;
            //this.player.connection.send(new ClientboundContainerClosePacket(this.containerMenu.containerId));
        } else {
            this.open();
        }
    }

    @Override
    public ServerPlayer getPlayer() {
        return this.player;
    }
    @Override
    public boolean isOpen() {
        return this.open;
    }

    @Override
    public boolean open() {
        this.reOpen = true;

        if (this.player.containerMenu != this.player.inventoryMenu && this.player.containerMenu != this.containerMenu) {
            this.player.closeContainer();
        }
        if (containerMenu == null) {
            this.containerMenu = new FakeMenu(this);
        }
        this.player.containerMenu = this.containerMenu;

        this.player.connection.send(new ClientboundBundlePacket(List.of(
                new ClientboundBlockUpdatePacket(this.signEntity.getBlockPos(), this.type),
                this.signEntity.getUpdatePacket(),
                new ClientboundOpenSignEditorPacket(this.signEntity.getBlockPos(), SignTextSlot.FRONT)
        )));

        this.reOpen = false;
        this.open = true;

        return true;
    }

    @Override
    public void close(boolean skipSync) {
        if (this.open && !this.reOpen) {
            this.open = false;
            this.reOpen = false;

            if (skipSync && this.player.containerMenu == this.containerMenu) {
                this.player.doCloseContainer();
            } else {
                this.player.closeContainer();
            }

            this.onManualClose();
        } else {
            this.reOpen = false;
            this.open();
        }
    }

    @Override
    public void onRemoved() {
        if (!this.player.hasDisconnected()) {
            this.player.connection.send(new ClientboundBlockUpdatePacket(player.level(), signEntity.getBlockPos()));
            if (this.player.level().getBlockEntity(signEntity.getBlockPos()) instanceof BlockEntity blockEntity) {
                var p = blockEntity.getUpdatePacket();
                if (p != null) {
                    this.player.connection.send(p);
                }
            }
        }
    }

    @Override
    public boolean getAutoUpdate() {
        return this.autoUpdate;
    }

    @Override
    public void setAutoUpdate(boolean value) {
        this.autoUpdate = value;
    }

    /**
     * Used internally to receive input from the client
     */
    @ApiStatus.Internal
    public void setLineInternal(int line, Component text) {
        if (this.reOpen && this.sendLineUpdate.contains(line)) {
            this.sendLineUpdate.remove((Integer) line);
        } else {
            this.signEntity.setText(this.signEntity.getText(SignTextSlot.FRONT).asMutable().setLine(line, text).asImmutable(), SignTextSlot.FRONT);
            this.texts[line] = text;
        }
    }

    @Deprecated
    @Override
    public void setTitle(Component title) {
    }

    @Deprecated
    @Override
    public Component getTitle() {
        return null;
    }

    @Deprecated
    @Override
    public MenuType<?> getType() {
        return null;
    }

    @Deprecated
    @Override
    public int getSyncId() {
        return -1;
    }
}
