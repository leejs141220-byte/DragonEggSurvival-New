package dev.dragoneggsurvival;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class DragonEggSurvivalPlugin extends JavaPlugin {

    @Override
    public void onEnable() {
        getLogger().info("DragonEggSurvival 플러그인이 시작되었습니다.");
        getLogger().warning("현재는 빌드 환경 확인용 기본 골격입니다. 게임 규칙 기능은 아직 추가되지 않았습니다.");
    }

    @Override
    public void onDisable() {
        getLogger().info("DragonEggSurvival 플러그인이 종료되었습니다.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("des")) {
            return false;
        }

        sender.sendMessage(ChatColor.LIGHT_PURPLE + "[드래곤알 서바이벌] "
                + ChatColor.WHITE + "플러그인 기본 골격이 정상적으로 실행 중입니다.");
        sender.sendMessage(ChatColor.GRAY + "아직 게임 규칙 기능은 구현되지 않았습니다.");
        return true;
    }
}
