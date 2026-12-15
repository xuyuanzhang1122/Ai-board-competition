package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.common.ResultCode;
import com.ym.ai_story_studio_server.creation.CreationTypes.Brief;
import com.ym.ai_story_studio_server.creation.CreationTypes.Source;
import com.ym.ai_story_studio_server.exception.BusinessException;
import java.util.List;

/** Prepared titles already stored for the competition. No additional official topics are invented here. */
public final class GuideTopics {
    public record Card(String id, String title, String summary, String kind, String materials) {}

    private GuideTopics() {}

    public static List<Card> cards() {
        return List.of(
                card("eight-immortals", "八仙过海", "从蓬莱海岸出发，讲一段各显本领、合力渡海的故事。", "民间传说"),
                card("qi-jiguang", "戚继光·蓬莱练兵", "以山东海防为背景，聚焦一次训练和守护家园的决心。", "历史演绎"),
                card("su-shi", "苏轼·登州海市", "让海雾、楼影和诗句交织，呈现登州海市的诗意想象。", "诗意改编"));
    }

    public static Brief brief(String id) {
        return switch (id) {
            case "eight-immortals" -> brief(
                    "参赛短片《八仙过海》：以蓬莱海岸为起点，改编八仙各显本领、合力渡海的民间传说",
                    "题材性质：民间传说改编，不是历史事件复原。30 秒、4 个镜头，按海岸相聚、各显本领、合力渡浪、远望蓬莱展开。剧本开头写明民间传说改编。",
                    new Source("penglai_culture", "蓬莱区人民政府：历史文化", "https://www.penglai.gov.cn/art/2020/6/16/art_13313_975837.html", "仅提炼地方文化背景"));
            case "qi-jiguang" -> brief(
                    "参赛短片《海防少年志》：以戚继光在蓬莱参与山东海防为背景，艺术演绎一段练兵故事",
                    "历史背景下的艺术演绎。30 秒、4 个镜头，按海风与号令、训练受挫、重新协作、守望海岸展开。不要把闽浙战役移到蓬莱。",
                    new Source("qi_shandong_defense", "烟台市人民政府：传承红色精神，弘扬历史文化", "https://www.yantai.gov.cn/art/2019/11/27/art_12809_2562163.html", "仅提炼戚继光在蓬莱备倭山东的背景"));
            case "su-shi" -> brief(
                    "参赛短片《东坡望海》：从苏轼《海市（并叙）》出发，诗意改编登州海市故事",
                    "诗意改编。30 秒、4 个镜头，按临海远望、雾中楼影、提笔成诗、海天留白展开。只引用古诗短句并注明作者篇名。",
                    new Source("su_shi_haishi", "苏轼《海市（并叙）》", "https://zh.wikisource.org/wiki/海市（並敘）", "仅引用注明作者篇名的古诗短句"));
            default -> throw new BusinessException(ResultCode.PARAM_INVALID, "没有这个已准备的标题");
        };
    }

    public static String visualPrompt(String id) {
        return switch (id) {
            case "eight-immortals" -> "蓬莱海岸，清晨薄雾，八仙群像在浪头各显本领，国风奇幻，构图清晰，不要字幕、水印或画外文字。";
            case "qi-jiguang" -> "蓬莱水城海防，海风与号令，年轻士兵重新列队守望海岸，历史艺术演绎，自然光，不要字幕或水印。";
            case "su-shi" -> "登州海面，海雾中隐现楼影，一位文人临海远望，诗意留白，不要字幕、水印或现代景物。";
            default -> throw new BusinessException(ResultCode.PARAM_INVALID, "没有这个已准备的标题");
        };
    }

    public static String partialInstruction() {
        return "保持题材性质说明，只调整这一镜的画面节奏，不新增事实、来源或角色。";
    }

    private static Card card(String id, String title, String summary, String kind) {
        return new Card(id, title, summary, kind, brief(id).materials());
    }

    private static Brief brief(String theme, String materials, Source source) {
        return new Brief(theme, "", "", "", 30, "16:9", materials, List.of(source));
    }
}
