package top.xiaotang27.trdm.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** ModMenu 入口：装了 Mod Menu 才加载，在模组列表提供打开通用设置的按钮。 */
public class TrdmModMenuIntegration implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return parent -> new TrdmConfigScreen(parent);
    }
}
