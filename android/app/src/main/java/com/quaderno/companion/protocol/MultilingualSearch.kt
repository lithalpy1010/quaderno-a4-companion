package com.quaderno.companion.protocol

import android.os.Build
import java.text.Normalizer

/**
 * Multilingual filename search matcher supporting:
 *  - English (case-insensitive, fullwidth/halfwidth NFKC normalization, multi-keyword AND)
 *  - Traditional Chinese <-> Simplified Chinese (Android ICU Transliterator on API 29+ & built-in table)
 *  - Japanese (Hiragana <-> Katakana <-> Halfwidth Katakana + Shinjitai kanji <-> Trad/Simp Chinese)
 */
object MultilingualSearch {

    // Japanese Shinjitai + common Traditional -> Simplified canonical map
    // Works on all API levels (including JVM unit tests & Android 8-9) and augments ICU with JP Shinjitai.
    private val JP_AND_TC_TO_CANONICAL: Map<Char, Char> = buildMap {
        val pairs = listOf(
            // Japanese Shinjitai -> Simplified Chinese canonical
            '読' to '读', '書' to '书', '気' to '气', '発' to '发', '転' to '转',
            '変' to '变', '広' to '广', '対' to '对', '応' to '应', '楽' to '乐',
            '芸' to '艺', '鉄' to '铁', '駅' to '驿', '円' to '圆', '実' to '实',
            '図' to '图', '画' to '画', '絵' to '绘', '売' to '卖', '価' to '价',
            '帰' to '归', '戦' to '战', '圧' to '压', '歳' to '岁', '伝' to '传',
            '従' to '从', '懐' to '怀', '竜' to '龙', '歴' to '历', '暦' to '历',
            '観' to '观', '権' to '权', '検' to '检', '験' to '验', '険' to '险',
            '県' to '县', '経' to '经', '軽' to '轻', '継' to '继', '撃' to '击',
            '厳' to '严', '顕' to '显', '構' to '构', '講' to '讲', '鉱' to '矿',
            '雑' to '杂', '賛' to '赞', '残' to '残', '児' to '儿', '獣' to '兽',
            '縦' to '纵', '処' to '处', '諸' to '诸', '奨' to '奖', '焼' to '烧',
            '証' to '证', '乗' to '乘', '剰' to '剩', '触' to '触', '尽' to '尽',
            '随' to '随', '数' to '数', '声' to '声', '斉' to '齐', '摂' to '摄',
            '節' to '节', '専' to '专', '浅' to '浅', '践' to '践', '銭' to '钱',
            '潜' to '潜', '繊' to '纤', '禅' to '禅', '双' to '双', '捜' to '搜',
            '挿' to '插', '騒' to '骚', '増' to '增', '臓' to '脏', '蔵' to '藏',
            '贈' to '赠', '属' to '属', '続' to '续', '帯' to '带', '滞' to '滞',
            '択' to '择', '沢' to '泽', '単' to '单', '担' to '担', '団' to '团',
            '弾' to '弹', '断' to '断', '遅' to '迟', '昼' to '昼', '鋳' to '铸',
            '庁' to '厅', '聴' to '听', '鎮' to '镇', '逓' to '递', '点' to '点',
            '党' to '党', '灯' to '灯', '当' to '当', '闘' to '斗', '独' to '独',
            '悩' to '恼', '脳' to '脑', '廃' to '废', '髪' to '发', '抜' to '拔',
            '浜' to '滨', '賓' to '宾', '頻' to '频', '仏' to '佛', '払' to '拂',
            '辺' to '边', '弁' to '辩', '宝' to '宝', '豊' to '丰', '万' to '万',
            '満' to '满', '麺' to '面', '訳' to '译', '薬' to '药', '与' to '与',
            '予' to '予', '余' to '余', '誉' to '誉', '揺' to '摇', '様' to '样',
            '来' to '来', '頼' to '赖', '乱' to '乱', '覧' to '览', '欄' to '栏',
            '両' to '两', '猟' to '猎', '緑' to '绿', '涙' to '泪', '塁' to '垒',
            '類' to '类', '励' to '励', '礼' to '礼', '霊' to '灵', '齢' to '龄',
            '恋' to '恋', '練' to '练', '錬' to '炼', '炉' to '炉', '労' to '劳',
            '楼' to '楼', '録' to '录', '湾' to '湾', '国' to '国', '学' to '学',
            '体' to '体',
            // High-frequency Traditional Chinese -> Simplified Chinese canonical
            '數' to '数', '讀' to '读', '閱' to '阅', '筆' to '笔', '記' to '记',
            '錄' to '录', '會' to '会', '議' to '议', '專' to '专', '計' to '计',
            '劃' to '划', '檔' to '档', '體' to '体', '學' to '学', '國' to '国',
            '電' to '电', '腦' to '脑', '資' to '资', '訊' to '讯', '畫' to '画',
            '圖' to '图', '網' to '网', '頁' to '页', '轉' to '转', '換' to '换',
            '檢' to '检', '尋' to '寻', '語' to '语', '據' to '据', '統' to '统',
            '論' to '论', '經' to '经', '濟' to '济', '醫' to '医', '藥' to '药',
            '機' to '机', '構' to '构', '發' to '发', '問' to '问', '題' to '题',
            '說' to '说', '話' to '话', '時' to '时', '間' to '间', '點' to '点',
            '條' to '条', '報' to '报', '節' to '节', '約' to '约', '總' to '总',
            '結' to '结', '進' to '进', '實' to '实', '驗' to '验', '證' to '证',
            '試' to '试', '練' to '练', '習' to '习', '備' to '备', '註' to '注',
            '標' to '标', '簽' to '签', '範' to '范', '紙' to '纸', '寫' to '写',
            '聽' to '听', '見' to '见', '視' to '视', '頻' to '频', '聲' to '声',
            '樂' to '乐', '譜' to '谱', '戲' to '戏', '藝' to '艺', '術' to '术',
            '歷' to '历', '曆' to '历', '廣' to '广', '鐵' to '铁', '驛' to '驿',
            '圓' to '圆', '氣' to '气', '變' to '变', '傳' to '传', '賣' to '卖',
            '買' to '买', '價' to '价', '錢' to '钱', '銀' to '银', '業' to '业',
            '務' to '务', '員' to '员', '長' to '长', '門' to '门', '開' to '开',
            '閉' to '闭', '東' to '东', '車' to '车', '馬' to '马', '鳥' to '鸟',
            '魚' to '鱼', '龍' to '龙', '風' to '风', '雲' to '云', '飛' to '飞',
            '館' to '馆', '飯' to '饭', '飲' to '饮', '養' to '养', '餘' to '余',
            '優' to '优', '準' to '准', '師' to '师', '導' to '导', '廳' to '厅',
            '廠' to '厂', '應' to '应', '當' to '当', '與' to '与', '為' to '为',
            '從' to '从', '對' to '对', '將' to '将', '層' to '层', '屬' to '属',
            '歲' to '岁', '島' to '岛', '嶺' to '岭', '帶' to '带', '幫' to '帮',
            '幹' to '干', '庫' to '库', '張' to '张', '強' to '强', '歸' to '归',
            '徹' to '彻', '態' to '态', '懷' to '怀', '戰' to '战', '戶' to '户',
            '執' to '执', '壓' to '压', '壞' to '坏', '場' to '场', '塊' to '块',
            '堅' to '坚', '處' to '处', '複' to '复', '夢' to '梦', '夠' to '够',
            '頭' to '头', '獎' to '奖', '奧' to '奥', '婦' to '妇', '媽' to '妈',
            '孫' to '孙', '審' to '审', '寬' to '宽', '寵' to '宠', '寶' to '宝',
            '繁' to '繁', '簡' to '简', '週' to '周', '計' to '计', '靈' to '灵',
            '單' to '单', '待' to '待', '辦' to '办', '清' to '清', '設' to '设',
            '訂' to '订', '製' to '制', '連' to '连', '線' to '线', '關' to '关',
            '無' to '无', '萬' to '万', '華' to '华', '臺' to '台', '灣' to '湾',
            '雜' to '杂', '誌' to '志', '譯' to '译', '詞' to '词', '典' to '典',
            '課' to '课', '程' to '程', '講' to '讲', '義' to '义', '研' to '研',
            '究' to '究', '報' to '报', '告' to '告', '測' to '测', '評' to '评',
            '選' to '选', '項' to '项', '類' to '类', '別' to '别', '組' to '组',
            '織' to '织', '管' to '管', '理' to '理', '運' to '运', '動' to '动',
            '產' to '产', '品' to '品', '銷' to '销', '售' to '售', '財' to '财',
            '稅' to '税', '帳' to '账', '號' to '号', '碼' to '码', '密' to '密',
            '鑰' to '钥', '鎖' to '锁', '權' to '权', '限' to '限', '預' to '预',
            '覽' to '览', '編' to '编', '輯' to '辑', '刪' to '删', '復' to '复',
            '製' to '制', '移' to '移', '儲' to '储', '存' to '存', '載' to '载',
            '傳' to '传', '輸' to '输', '步' to '步', '雙' to '双', '單' to '单',
            '夾' to '夹', '錯' to '错', '誤' to '误', '警' to '警', '確' to '确',
            '認' to '认', '許' to '许', '歡' to '欢', '迎' to '迎', '謝' to '谢'
        )
        for ((k, v) in pairs) put(k, v)
    }

    private val icuTradToSimp: Any? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                android.icu.text.Transliterator.getInstance("Traditional-Simplified")
            }.getOrNull()
        } else null
    }

    /**
     * Normalize text for cross-script search across English, Traditional Chinese,
     * Simplified Chinese, and Japanese (Hiragana / Katakana / Shinjitai).
     */
    fun normalize(text: String): String {
        if (text.isBlank()) return ""
        // 1. NFKC: fullwidth Latin/digits -> ASCII, halfwidth katakana -> fullwidth katakana
        var s = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()

        // 2. Android API 29+ system ICU Traditional -> Simplified (covers all ~3,000+ CLDR CJK chars)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val tr = icuTradToSimp
            if (tr is android.icu.text.Transliterator) {
                s = runCatching { tr.transliterate(s) }.getOrDefault(s)
            }
        }

        // 3. Map Katakana -> Hiragana (exact Unicode offset -0x60) + JP Shinjitai/TC -> Simplified canonical
        val sb = StringBuilder(s.length)
        for (ch in s) {
            val mapped = when {
                ch in '\u30A1'..'\u30F6' -> (ch.code - 0x60).toChar() // Katakana -> Hiragana
                else -> JP_AND_TC_TO_CANONICAL[ch] ?: ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    /**
     * Returns true if the candidate filename/path matches ALL whitespace-separated query tokens.
     */
    fun matches(candidateName: String, candidatePath: String, rawQuery: String): Boolean {
        val normQuery = normalize(rawQuery).trim()
        if (normQuery.isEmpty()) return true
        val tokens = normQuery.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        val haystack = normalize("$candidateName $candidatePath")
        return tokens.all { token -> haystack.contains(token) }
    }

    /**
     * Filter and rank remote entries (prioritizing exact filename matches over folder-path matches).
     */
    fun searchEntries(
        entries: List<RemoteEntry>,
        rawQuery: String,
        currentFolderOnly: Boolean = false,
        currentFolder: String = "Document"
    ): List<RemoteEntry> {
        val normQuery = normalize(rawQuery).trim()
        if (normQuery.isEmpty()) return emptyList()

        val scope = if (currentFolderOnly) {
            val prefix = "${currentFolder.trimEnd('/')}/"
            entries.filter { it.entryPath.startsWith(prefix) }
        } else {
            entries
        }

        return scope
            .filter { matches(it.entryName, it.entryPath, normQuery) }
            .sortedWith(
                compareBy<RemoteEntry> { it.isFolder } // Documents first for instant remote open
                    .thenByDescending { normalize(it.entryName).contains(normQuery) }
                    .thenBy { it.entryName.lowercase() }
            )
    }
}
