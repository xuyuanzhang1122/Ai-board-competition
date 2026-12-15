package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.common.ResultCode;
import com.ym.ai_story_studio_server.creation.CreationTypes.Brief;
import com.ym.ai_story_studio_server.creation.CreationTypes.Source;
import com.ym.ai_story_studio_server.exception.BusinessException;
import java.util.List;
import java.util.Set;

/** Prepared titles already stored for the competition. No additional official topics are invented here. */
public final class GuideTopics {
    private static final Set<String> PREPARED_SOURCE_IDS = Set.of("penglai_culture", "qi_shandong_defense", "su_shi_haishi");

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

    public static String title(String id) {
        return switch (id) {
            case "eight-immortals" -> "八仙过海";
            case "qi-jiguang" -> "戚继光·蓬莱练兵";
            case "su-shi" -> "苏轼·登州海市";
            default -> throw new BusinessException(ResultCode.PARAM_INVALID, "没有这个已准备的标题");
        };
    }

    public static String titleOrEmpty(String id) {
        if (id == null || id.isBlank()) return "";
        return switch (id) {
            case "eight-immortals" -> "八仙过海";
            case "qi-jiguang" -> "戚继光·蓬莱练兵";
            case "su-shi" -> "苏轼·登州海市";
            default -> "";
        };
    }

    public static String factType(String id) {
        return switch (id) {
            case "eight-immortals" -> "民间传说";
            case "qi-jiguang", "su-shi" -> "公开历史资料";
            default -> throw new BusinessException(ResultCode.PARAM_INVALID, "没有这个已准备的标题");
        };
    }

    public static boolean isPreparedSourceId(String sourceId) {
        return sourceId != null && PREPARED_SOURCE_IDS.contains(sourceId);
    }

    public static boolean isPreparedBrief(Brief brief) {
        return brief != null && brief.sources() != null
                && brief.sources().stream().anyMatch(source -> source != null && isPreparedSourceId(source.id()));
    }

    public static String visualPrompt(String id) {
        return visualPrompt(id, false);
    }

    public static String visualPrompt(String id, boolean video) {
        if (video) {
            return switch (id) {
                case "eight-immortals" -> "八仙过海：中国传统神话场景。波涛汹涌的东海海面上，八位中国古代神仙——汉钟离摇着芭蕉扇、张果老倒骑毛驴、韩湘子吹玉笛、铁拐李拄铁拐背葫芦、吕洞宾背宝剑、何仙姑手持荷花、蓝采和提花篮、曹国舅持玉板——各持法宝，踏着各自的法器在翻滚的海浪上前行，衣袂随风飘动，浪花飞溅。镜头缓慢横移，中国传统工笔画、国风动画风格。";
                case "qi-jiguang" -> "明代历史国风场景《戚继光·蓬莱练兵》：山东蓬莱水城海防校场，海风猎猎，旌旗招展。身披铠甲的年轻将领戚继光手按佩剑下达号令，明军水师士兵手持长枪与藤牌整齐变阵操练，远处水城城墙与战船清晰可见，海浪拍岸。镜头缓慢推进，中国风写实动画风格，16:9 横幅，不要字幕或水印。";
                case "su-shi" -> "北宋诗意国风场景《苏轼·登州海市》：登州蓬莱阁临海高台，身着宋代青袍、头戴东坡巾的文人苏轼临风远望，衣袂轻拂；远处海面云雾缓缓流动，海市蜃楼中的古朴亭台楼阁在薄雾中若隐若现，海鸥掠过海天之间。镜头缓慢横移，宋代青绿山水国风动画风格，诗意留白，16:9 横幅，不要字幕或水印。";
                default -> throw new BusinessException(ResultCode.PARAM_INVALID, "没有这个已准备的标题");
            };
        }
        return switch (id) {
            case "eight-immortals" -> "中国传统神话故事《八仙过海》国风插画：八位古代神仙站在汹涌的东海海面上，各自踏着法器过海：汉钟离脚下芭蕉扇、张果老骑着毛驴踩浪、韩湘子踏着玉笛、铁拐李踏着大葫芦、吕洞宾踏着宝剑、何仙姑踏着荷花、蓝采和踏着花篮、曹国舅踏着玉板。一共恰好八个人，各具特征，画面中清楚可见大海与翻滚的浪花。工笔重彩，中国风，细节丰富，16:9 横幅。";
            case "qi-jiguang" -> "中国明代历史题材国风插画《戚继光·蓬莱练兵》：山东蓬莱水城海岸校场，晨雾海风中，年轻将领戚继光身披明代铠甲、手按佩剑立于高台指挥，台下数十名明军水师士兵身着战袍、手持长枪与藤牌整齐列阵操练，背后可见古水城城墙、战船帆影与蔚蓝渤海海面。工笔写实，中国风，电影光影，细节丰富，16:9 横幅，不要字幕或水印。";
            case "su-shi" -> "中国宋代诗意国风插画《苏轼·登州海市》：北宋文人苏轼身着青灰宋代官袍、头戴东坡巾，立于山东登州蓬莱阁临海高台之上极目远眺，右手轻扶栏杆、左手执卷；前方苍茫海面上云雾翻涌，海市蜃楼中隐约浮现仙山楼阁与飞檐亭台，远处天水相接、晚霞微染。青绿山水与工笔淡彩结合，宋画意境，诗意留白，16:9 横幅，不要字幕或水印。";
            default -> throw new BusinessException(ResultCode.PARAM_INVALID, "没有这个已准备的标题");
        };
    }

    public static String stylePrefix(String id) {
        if (id == null || id.isBlank()) return "";
        return switch (id) {
            case "eight-immortals" -> "中国传统神话《八仙过海》工笔重彩国风风格，八位中国古代神仙（汉钟离、张果老、韩湘子、铁拐李、吕洞宾、何仙姑、蓝采和、曹国舅）与东海翻滚浪花，16:9 横幅，无字幕无水印。";
            case "qi-jiguang" -> "中国明代历史题材《戚继光·蓬莱练兵》工笔写实国风风格，山东蓬莱水城海岸校场与明军水师，电影光影，16:9 横幅，无字幕无水印。";
            case "su-shi" -> "中国宋代诗意题材《苏轼·登州海市》青绿山水与工笔淡彩国风风格，登州蓬莱阁临海高台与海市云雾，诗意留白，16:9 横幅，无字幕无水印。";
            default -> "";
        };
    }

    /** Topic-specific art style for individual character/prop/scene assets (without forcing all characters into one frame). */
    public static String assetStylePrefix(String id) {
        if (id == null || id.isBlank()) return "";
        return switch (id) {
            case "eight-immortals" -> "中国传统神话《八仙过海》工笔重彩国风风格，细节丰富，线条精致";
            case "qi-jiguang" -> "中国明代历史题材《戚继光·蓬莱练兵》工笔写实国风风格，电影光影，细节丰富";
            case "su-shi" -> "中国宋代诗意题材《苏轼·登州海市》青绿山水与工笔淡彩国风风格，宋画意境，细节精致";
            default -> "";
        };
    }

    public static String shotVisualPrompt(String topicId, String shotVisual) {
        String visual = shotVisual == null ? "" : shotVisual.trim();
        String prefix = stylePrefix(topicId);
        if (prefix.isBlank()) return visual;
        if (visual.isBlank()) return prefix;
        if (visual.startsWith(prefix)) return visual;
        return prefix + "画面内容：" + visual;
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
