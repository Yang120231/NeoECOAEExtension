package cn.dancingsnow.neoecoae.gui.common;

import appeng.core.localization.ButtonToolTips;
import cn.dancingsnow.neoecoae.NeoECOAE;
import cn.dancingsnow.neoecoae.gui.theme.AETextures;
import cn.dancingsnow.neoecoae.gui.theme.ECOIcon;
import cn.dancingsnow.neoecoae.platform.ui.runtime.gui.ui.elements.Button;
import cn.dancingsnow.neoecoae.platform.ui.runtime.gui.ui.event.HoverTooltips;
import cn.dancingsnow.neoecoae.platform.ui.runtime.gui.ui.event.UIEvents;
import guideme.Guide;
import guideme.GuidesCommon;
import guideme.PageAnchor;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.fml.ModList;

import java.util.List;

/** Creates a host toolbar button that opens a GuideME page. */
public final class GuideButton {
    private GuideButton() {
    }

    public static void registerClientGuide() {
        if (ModList.get().isLoaded("guideme")) {
            GuideME.register();
        }
    }

    public static Button create(Player player, String page) {
        Button button = HostSideButtonBar.createButton()
            .noText()
            .addPostIcon(AETextures.icon(ECOIcon.HELP));
        if (!ModList.get().isLoaded("guideme")) {
            button.setDisplay(false);
            return button;
        }
        button.setOnClick(ignored -> GuideME.open(player, page))
            .addEventListener(UIEvents.HOVER_TOOLTIPS, event -> event.hoverTooltips = new HoverTooltips(
                List.of(
                    ButtonToolTips.OpenGuide.text().withStyle(neColor -> neColor.withColor(-1)),
                    Component.translatable("itemGroup.neoecoae.main").withStyle(ChatFormatting.GRAY)),
                null,
                null,
                null));
        return button;
    }

    private static final class GuideME {
        private static final ResourceLocation GUIDE_ID = NeoECOAE.id("guide");

        static void register() {
            Guide.builder(GUIDE_ID)
                .startPage(NeoECOAE.id("neoecoae_intro/index.md"))
                .build();
        }

        static void open(Player player, String page) {
            GuidesCommon.openGuide(player, GUIDE_ID, PageAnchor.parse(page));
        }
    }
}
