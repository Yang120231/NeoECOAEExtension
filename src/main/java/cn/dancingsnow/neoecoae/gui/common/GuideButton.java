package cn.dancingsnow.neoecoae.gui.common;

import cn.dancingsnow.neoecoae.gui.theme.ECOIcon;
import appeng.core.AppEng;
import appeng.core.localization.ButtonToolTips;
import cn.dancingsnow.neoecoae.gui.theme.AETextures;
import cn.dancingsnow.neoecoae.platform.ui.runtime.gui.ui.elements.Button;
import cn.dancingsnow.neoecoae.platform.ui.runtime.gui.ui.event.HoverTooltips;
import cn.dancingsnow.neoecoae.platform.ui.runtime.gui.ui.event.UIEvents;
import guideme.GuidesCommon;
import guideme.PageAnchor;
import net.minecraft.ChatFormatting;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.fml.ModList;

import java.util.List;

/** Creates a host toolbar button that opens a GuideME page. */
public final class GuideButton {
    private GuideButton() {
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
                    ButtonToolTips.OpenGuideDetail.text().withStyle(ChatFormatting.GRAY)),
                null,
                null,
                null));
        return button;
    }

    private static final class GuideME {
        static void open(Player player, String page) {
            GuidesCommon.openGuide(player, AppEng.makeId("guide"), PageAnchor.parse(page));
        }
    }
}
