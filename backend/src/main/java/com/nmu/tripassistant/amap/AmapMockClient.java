package com.nmu.tripassistant.amap;

import com.nmu.tripassistant.agent.dto.PoiCandidate;
import com.nmu.tripassistant.agent.dto.WeatherDay;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public class AmapMockClient implements AmapClient {

    private static final Set<String> GENERIC_KEYWORDS = Set.of(
            "景点", "美食", "酒店", "舒适酒店", "住宿", "餐饮", "餐厅", "旅游"
    );

    @Override
    public List<PoiCandidate> searchPoi(String city, String keyword, String type) {
        String cleanCity = normalizeCity(city);
        List<PoiCandidate> byCityAndType = catalog().stream()
                .filter(p -> cleanCity == null || cityContains(p, cleanCity))
                .filter(p -> type == null || type.isBlank() || p.type().equalsIgnoreCase(type))
                .collect(Collectors.toList());
        if (byCityAndType.isEmpty()) {
            return List.of();
        }
        String kw = keyword == null ? "" : keyword.trim();
        if (isGenericKeyword(kw, cleanCity)) {
            return byCityAndType.stream().limit(15).collect(Collectors.toList());
        }
        List<PoiCandidate> matched = byCityAndType.stream()
                .filter(p -> matchesKeyword(p, kw))
                .limit(15)
                .collect(Collectors.toList());
        if (!matched.isEmpty()) {
            return matched;
        }
        return byCityAndType.stream().limit(15).collect(Collectors.toList());
    }

    private boolean isGenericKeyword(String kw, String cleanCity) {
        if (kw.isBlank()) {
            return true;
        }
        if (GENERIC_KEYWORDS.contains(kw)) {
            return true;
        }
        if (cleanCity != null && (kw.equals(cleanCity) || kw.equals(cleanCity + "景点")
                || kw.equals(cleanCity + "美食") || kw.equals(cleanCity + "酒店"))) {
            return true;
        }
        return false;
    }

    private boolean matchesKeyword(PoiCandidate p, String kw) {
        if (kw.contains("室内") || kw.contains("博物馆") || kw.contains("展馆") || kw.contains("美术馆")) {
            return p.indoor() || p.name().contains(kw) || (p.tip() != null && p.tip().contains(kw));
        }
        if (kw.contains("经济")) {
            return (p.tip() != null && p.tip().contains("经济")) || (p.cost() != null && p.cost() <= 450);
        }
        if (kw.contains("豪华")) {
            return (p.tip() != null && p.tip().contains("豪华")) || (p.cost() != null && p.cost() >= 850);
        }
        if (kw.contains("舒适")) {
            return (p.tip() != null && p.tip().contains("舒适")) || (p.cost() != null && p.cost() > 450 && p.cost() < 900);
        }
        return p.name().contains(kw)
                || (p.tip() != null && p.tip().contains(kw))
                || (p.address() != null && p.address().contains(kw));
    }

    @Override
    public List<WeatherDay> weather(String city, int days) {
        List<WeatherDay> list = new ArrayList<>();
        boolean rainyCity = city != null && (city.contains("成都") || city.contains("杭州") || city.contains("桂林"));
        for (int i = 0; i < Math.max(days, 1); i++) {
            boolean rainy = rainyCity && i == 1;
            list.add(new WeatherDay(
                    LocalDate.now().plusDays(i).toString(),
                    rainy ? "小雨" : "晴",
                    rainy ? "16~22℃" : "18~26℃",
                    rainy,
                    rainy ? "薄外套、折叠伞" : "衬衫、薄外套"
            ));
        }
        return list;
    }

    @Override
    public RouteResult direction(double originLng, double originLat, double destLng, double destLat) {
        double dist = haversine(originLat, originLng, destLat, destLng);
        int meter = (int) Math.max(400, dist);
        int sec = Math.max(180, meter / 9);
        // 构造含轻度中点弯曲的折线，便于地图与纸上投影辨识路径走向
        double midLng = (originLng + destLng) / 2.0 + (destLat - originLat) * 0.08;
        double midLat = (originLat + destLat) / 2.0 - (destLng - originLng) * 0.08;
        String polyline = String.format(Locale.ROOT, "%.6f,%.6f;%.6f,%.6f;%.6f,%.6f",
                originLng, originLat, midLng, midLat, destLng, destLat);
        return new RouteResult(sec, meter, polyline, "driving");
    }

    static double haversine(double lat1, double lng1, double lat2, double lng2) {
        double r = 6371000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }

    private String normalizeCity(String city) {
        if (city == null || city.isBlank()) {
            return null;
        }
        String c = city.trim();
        return c.endsWith("市") && c.length() > 2 ? c.substring(0, c.length() - 1) : c;
    }

    private boolean cityContains(PoiCandidate p, String city) {
        if (city == null) {
            return true;
        }
        return (p.address() != null && p.address().contains(city))
                || (p.tip() != null && p.tip().contains(city));
    }

    public static List<PoiCandidate> catalog() {
        List<PoiCandidate> all = new ArrayList<>();
        all.addAll(hangzhou());
        all.addAll(chengdu());
        all.addAll(xian());
        all.addAll(xiamen());
        all.addAll(beijing());
        all.addAll(shanghai());
        all.addAll(moreCities());
        return all;
    }

    private static PoiCandidate p(String id, String name, String type, String address,
                                  String lng, String lat, int cost, int duration, boolean indoor, String hours, String tip) {
        return new PoiCandidate(id, name, type, address, new BigDecimal(lng), new BigDecimal(lat),
                cost, duration, indoor, hours, tip);
    }

    private static List<PoiCandidate> hangzhou() {
        return List.of(
                p("hz-westlake", "西湖风景名胜区", "attraction", "杭州市西湖区龙井路1号", "120.1485", "30.2425", 0, 180, false, "全天", "杭州;免费;核心景区"),
                p("hz-lingyin", "灵隐寺", "attraction", "杭州市西湖区灵隐路法云弄1号", "120.1013", "30.2408", 75, 150, false, "07:00-18:15", "杭州;需预约"),
                p("hz-xixi", "西溪国家湿地公园", "attraction", "杭州市西湖区天目山路518号", "120.0630", "30.2740", 80, 180, false, "08:00-17:30", "杭州;慢节奏"),
                p("hz-hefang", "清河坊历史街区", "attraction", "杭州市上城区河坊街", "120.1650", "30.2450", 0, 90, false, "全天", "杭州;免费;小吃"),
                p("hz-leifeng", "雷峰塔景区", "attraction", "杭州市西湖区南山路15号", "120.1489", "30.2314", 40, 90, false, "08:00-17:30", "杭州;登高观湖"),
                p("hz-zhejiang-museum", "浙江省博物馆（孤山馆区）", "attraction", "杭州市西湖区孤山路25号", "120.1398", "30.2540", 0, 120, true, "09:00-17:00", "杭州;雨天替补;室内;免费"),
                p("hz-silk-museum", "中国丝绸博物馆", "attraction", "杭州市西湖区玉皇山路73-1号", "120.1518", "30.2225", 0, 120, true, "09:00-17:00", "杭州;雨天替补;室内;免费"),
                p("hz-art-museum", "浙江美术馆", "attraction", "杭州市西湖区南山路138号", "120.1570", "30.2318", 0, 100, true, "09:00-17:00", "杭州;雨天替补;室内;艺术"),
                p("hz-craft-museum", "中国刀剪剑博物馆", "attraction", "杭州市拱墅区小河路336号", "120.1375", "30.3175", 0, 110, true, "09:00-16:30", "杭州;室内;运河文化"),
                p("hz-food-zhiweiguan", "知味观·味庄", "food", "杭州市西湖区杨公堤10-12号", "120.1310", "30.2360", 95, 60, true, "10:30-21:00", "杭州;杭帮菜"),
                p("hz-food-xinbailu", "新白鹿餐厅（西湖银泰店）", "food", "杭州市上城区延安路98号", "120.1640", "30.2485", 70, 50, true, "10:30-21:30", "杭州;高性价比"),
                p("hz-food-louwailou", "楼外楼（孤山店）", "food", "杭州市西湖区孤山路30号", "120.1415", "30.2528", 130, 70, true, "10:30-21:00", "杭州;老字号"),
                p("hz-food-kuiyuanguan", "奎元馆片儿川", "food", "杭州市上城区解放路154号", "120.1695", "30.2510", 48, 45, true, "08:00-21:00", "杭州;面馆"),
                p("hz-food-longjing", "绿茶餐厅（龙井总店）", "food", "杭州市西湖区龙井路83号", "120.1190", "30.2280", 78, 60, true, "11:00-21:30", "杭州;茶园风味"),
                p("hz-food-waipojia", "外婆家（湖滨店）", "food", "杭州市上城区湖滨路", "120.1620", "30.2545", 65, 55, true, "10:30-21:30", "杭州;家常杭帮"),
                p("hz-hotel-youth", "西湖满觉陇清居客栈", "hotel", "杭州市西湖区满觉陇路", "120.1180", "30.2110", 280, 0, true, "全天", "杭州;经济型"),
                p("hz-hotel-mid", "杭州湖滨轻居酒店", "hotel", "杭州市上城区平海路", "120.1632", "30.2562", 520, 0, true, "全天", "杭州;舒适型"),
                p("hz-hotel-lux", "杭州西子湖四季酒店", "hotel", "杭州市西湖区灵隐路5号", "120.1290", "30.2465", 1380, 0, true, "全天", "杭州;豪华型")
        );
    }

    private static List<PoiCandidate> chengdu() {
        return List.of(
                p("cd-panda", "成都大熊猫繁育研究基地", "attraction", "成都市成华区熊猫大道1375号", "104.1450", "30.7330", 55, 180, false, "07:30-18:00", "成都;早去"),
                p("cd-jinli", "锦里古街", "attraction", "成都市武侯区武侯祠大街", "104.0480", "30.6460", 0, 90, false, "全天", "成都;免费"),
                p("cd-dufu", "杜甫草堂博物馆", "attraction", "成都市青羊区青华路37号", "104.0280", "30.6600", 50, 90, false, "08:00-18:00", "成都;园林"),
                p("cd-kuanzhai", "宽窄巷子", "attraction", "成都市青羊区长顺街", "104.0540", "30.6710", 0, 90, false, "全天", "成都;免费"),
                p("cd-peoplepark", "人民公园鹤鸣茶社", "attraction", "成都市青羊区少城路12号", "104.0565", "30.6598", 25, 110, false, "07:00-22:00", "成都;慢节奏"),
                p("cd-museum", "成都博物馆", "attraction", "成都市青羊区小河街1号", "104.0630", "30.6590", 0, 120, true, "09:00-17:00", "成都;室内;雨天替补;免费"),
                p("cd-jinsha", "金沙遗址博物馆", "attraction", "成都市青羊区金沙遗址路2号", "104.0125", "30.6815", 70, 140, true, "09:00-18:00", "成都;室内;雨天替补"),
                p("cd-science", "四川科技馆", "attraction", "成都市青羊区人民中路一段16号", "104.0660", "30.6625", 0, 120, true, "09:00-17:00", "成都;室内;雨天替补;亲子"),
                p("cd-natural", "成都自然博物馆", "attraction", "成都市成华区成华大道十里店路88号", "104.1408", "30.6768", 0, 120, true, "09:00-17:00", "成都;室内;免费"),
                p("cd-food-hotpot", "小龙坎老火锅（春熙店）", "food", "成都市锦江区春熙路", "104.0810", "30.6550", 115, 80, true, "11:00-22:30", "成都;川味火锅"),
                p("cd-food-skewer", "马路边边串串香", "food", "成都市武侯区致民路", "104.0725", "30.6420", 75, 65, true, "11:00-23:30", "成都;串串"),
                p("cd-food-chenmapo", "陈麻婆豆腐（青华路店）", "food", "成都市青羊区青华路", "104.0345", "30.6585", 68, 55, true, "10:30-21:00", "成都;经典川菜"),
                p("cd-food-longchaoshou", "龙抄手总店", "food", "成都市锦江区城守街", "104.0785", "30.6568", 45, 45, true, "09:00-21:00", "成都;老字号小吃"),
                p("cd-food-yulin", "玉林串串香", "food", "成都市武侯区玉林街", "104.0585", "30.6310", 80, 65, true, "11:00-23:00", "成都;本地人气"),
                p("cd-hotel-inn", "宽窄巷子清雅民宿", "hotel", "成都市青羊区宽巷子旁", "104.0520", "30.6700", 290, 0, true, "全天", "成都;经济型"),
                p("cd-hotel-mid", "春熙路太古里亚朵酒店", "hotel", "成都市锦江区红星路", "104.0815", "30.6540", 520, 0, true, "全天", "成都;舒适型"),
                p("cd-hotel-lux", "成都尼依格罗酒店", "hotel", "成都市锦江区红星路三段1号", "104.0825", "30.6555", 1180, 0, true, "全天", "成都;豪华型")
        );
    }

    private static List<PoiCandidate> xian() {
        return List.of(
                p("xa-terracotta", "秦始皇帝陵博物院（兵马俑）", "attraction", "西安市临潼区秦陵北路", "109.2780", "34.3850", 120, 180, true, "08:30-18:00", "西安;室内展坑;必去"),
                p("xa-wall", "西安明城墙", "attraction", "西安市碑林区南门", "108.9470", "34.2550", 54, 120, false, "08:00-22:00", "西安;傍晚骑行"),
                p("xa-muslim", "回民街", "attraction", "西安市莲湖区北院门", "108.9430", "34.2650", 0, 90, false, "全天", "西安;免费;美食"),
                p("xa-bell", "西安钟鼓楼", "attraction", "西安市莲湖区西大街", "108.9420", "34.2610", 50, 75, false, "08:30-21:30", "西安;地标"),
                p("xa-tang", "大唐不夜城", "attraction", "西安市雁塔区慈恩路", "108.9642", "34.2140", 0, 120, false, "全天", "西安;夜景;免费"),
                p("xa-history", "陕西历史博物馆", "attraction", "西安市雁塔区小寨东路91号", "108.9540", "34.2250", 0, 150, true, "09:00-17:30", "西安;室内;雨天替补;免费"),
                p("xa-beilin", "西安碑林博物馆", "attraction", "西安市碑林区三学街15号", "108.9510", "34.2535", 65, 110, true, "08:00-18:00", "西安;室内;书法石刻"),
                p("xa-museum", "西安博物院", "attraction", "西安市碑林区友谊西路72号", "108.9408", "34.2408", 0, 120, true, "09:00-17:30", "西安;室内;雨天替补;免费"),
                p("xa-food-laosun", "老孙家饭庄（东关店）", "food", "西安市碑林区东关正街", "108.9720", "34.2680", 65, 55, true, "10:00-21:00", "西安;牛羊肉泡馍"),
                p("xa-food-changan", "长安大牌档（小寨店）", "food", "西安市雁塔区小寨赛格", "108.9475", "34.2230", 88, 65, true, "10:30-21:30", "西安;陕菜集合"),
                p("xa-food-zhao", "子午路张记肉夹馍", "food", "西安市雁塔区翠华路", "108.9532", "34.2280", 38, 40, true, "08:30-21:00", "西安;肉夹馍凉皮"),
                p("xa-food-biang", "醉长安（书院门店）", "food", "西安市碑林区书院门", "108.9485", "34.2542", 82, 60, true, "11:00-21:30", "西安;葫芦鸡"),
                p("xa-hotel-eco", "钟楼南门轻舍民宿", "hotel", "西安市碑林区湘子庙街", "108.9455", "34.2565", 260, 0, true, "全天", "西安;经济型"),
                p("xa-hotel-mid", "西安钟楼美居酒店", "hotel", "西安市碑林区南大街", "108.9475", "34.2580", 480, 0, true, "全天", "西安;舒适型"),
                p("xa-hotel-lux", "西安威斯汀大酒店", "hotel", "西安市雁塔区慈恩路66号", "108.9635", "34.2175", 1060, 0, true, "全天", "西安;豪华型")
        );
    }

    private static List<PoiCandidate> xiamen() {
        return List.of(
                p("xm-gulangyu", "鼓浪屿风景名胜区", "attraction", "厦门市思明区鼓浪屿", "118.0620", "24.4470", 35, 240, false, "全天", "厦门;船票"),
                p("xm-huandao", "环岛路滨海木栈道", "attraction", "厦门市思明区环岛南路", "118.1600", "24.4320", 0, 100, false, "全天", "厦门;免费;骑行"),
                p("xm-nanputuo", "南普陀寺", "attraction", "厦门市思明区思明南路515号", "118.0930", "24.4420", 0, 90, false, "08:00-18:00", "厦门;免费;需预约"),
                p("xm-botanical", "厦门园林植物园", "attraction", "厦门市思明区虎园路25号", "118.1005", "24.4510", 30, 150, false, "06:30-18:00", "厦门;雨林多肉"),
                p("xm-museum", "厦门市博物馆", "attraction", "厦门市思明区体育路95号", "118.1010", "24.4850", 0, 120, true, "09:00-17:00", "厦门;室内;雨天替补;免费"),
                p("xm-science", "厦门科技馆", "attraction", "厦门市思明区体育路95号", "118.1025", "24.4842", 40, 120, true, "09:00-17:00", "厦门;室内;雨天替补"),
                p("xm-piano", "鼓浪屿钢琴博物馆", "attraction", "厦门市思明区港仔后路7号", "118.0645", "24.4435", 30, 90, true, "08:15-17:45", "厦门;室内;雨天替补"),
                p("xm-food-bashi", "八市海鲜排档", "food", "厦门市思明区开禾路第八市场", "118.0760", "24.4565", 130, 75, true, "11:00-22:00", "厦门;海鲜"),
                p("xm-food-shacha", "四里沙茶面", "food", "厦门市思明区湖滨四里", "118.1045", "24.4745", 42, 40, true, "08:00-20:30", "厦门;沙茶面"),
                p("xm-food-linjia", "临家闽南菜", "food", "厦门市思明区环岛干道", "118.1480", "24.4420", 110, 65, true, "11:00-21:30", "厦门;闽南菜"),
                p("xm-food-jiangmu", "好德来姜母鸭", "food", "厦门市思明区中山路", "118.0815", "24.4530", 72, 50, true, "10:00-21:30", "厦门;特色小吃"),
                p("xm-hotel-eco", "曾厝垵海风小筑民宿", "hotel", "厦门市思明区曾厝垵", "118.1245", "24.4265", 280, 0, true, "全天", "厦门;经济型"),
                p("xm-hotel-mid", "厦门鹭江海景酒店", "hotel", "厦门市思明区鹭江道54号", "118.0730", "24.4450", 580, 0, true, "全天", "厦门;舒适型"),
                p("xm-hotel-lux", "厦门七尚酒店", "hotel", "厦门市湖里区槟城道277号", "118.1650", "24.5180", 1450, 0, true, "全天", "厦门;豪华型")
        );
    }

    private static List<PoiCandidate> beijing() {
        return List.of(
                p("bj-gugong", "故宫博物院", "attraction", "北京市东城区景山前街4号", "116.3970", "39.9160", 60, 180, false, "08:30-17:00", "北京;需预约"),
                p("bj-tiananmen", "天安门广场", "attraction", "北京市东城区东长安街", "116.3975", "39.9030", 0, 60, false, "全天", "北京;免费"),
                p("bj-hutong", "南锣鼓巷与什刹海", "attraction", "北京市东城区南锣鼓巷", "116.4030", "39.9370", 0, 100, false, "全天", "北京;免费;胡同"),
                p("bj-yiheyuan", "颐和园", "attraction", "北京市海淀区新建宫门路19号", "116.2750", "39.9990", 30, 180, false, "06:30-18:00", "北京;皇家园林"),
                p("bj-tiantan", "天坛公园", "attraction", "北京市东城区天坛东里", "116.4108", "39.8822", 34, 120, false, "06:30-21:00", "北京;古建"),
                p("bj-national-museum", "中国国家博物馆", "attraction", "北京市东城区东长安街16号", "116.4015", "39.9052", 0, 150, true, "09:00-17:00", "北京;室内;雨天替补;免费"),
                p("bj-capital-museum", "首都博物馆", "attraction", "北京市西城区复兴门外大街16号", "116.3420", "39.9050", 0, 120, true, "09:00-17:00", "北京;室内;雨天替补;免费"),
                p("bj-art-museum", "中国美术馆", "attraction", "北京市东城区五四大街1号", "116.4090", "39.9255", 0, 110, true, "09:00-17:00", "北京;室内;雨天替补;免费"),
                p("bj-food-zhajiang", "海碗居老北京炸酱面", "food", "北京市东城区增光路", "116.4100", "39.9280", 70, 50, true, "10:30-21:30", "北京;京味面食"),
                p("bj-food-duck", "四季民福烤鸭店（故宫店）", "food", "北京市东城区南池子大街11号", "116.4028", "39.9140", 145, 75, true, "10:30-21:30", "北京;烤鸭"),
                p("bj-food-shabu", "南门涮肉（天坛店）", "food", "北京市东城区永内东街", "116.4085", "39.8745", 110, 70, true, "11:00-22:00", "北京;铜锅涮肉"),
                p("bj-food-huguo", "护国寺小吃总店", "food", "北京市西城区护国寺大街93号", "116.3735", "39.9325", 45, 45, true, "06:30-21:00", "北京;传统小吃"),
                p("bj-hotel-eco", "前门胡同轻住客栈", "hotel", "北京市东城区前门大街旁", "116.3982", "39.8955", 340, 0, true, "全天", "北京;经济型"),
                p("bj-hotel-mid", "北京王府井诺富特酒店", "hotel", "北京市东城区王府井大街", "116.4110", "39.9150", 620, 0, true, "全天", "北京;舒适型"),
                p("bj-hotel-lux", "北京王府半岛酒店", "hotel", "北京市东城区金鱼胡同8号", "116.4142", "39.9158", 1680, 0, true, "全天", "北京;豪华型")
        );
    }

    private static List<PoiCandidate> shanghai() {
        return List.of(
                p("sh-bund", "外滩万国建筑博览群", "attraction", "上海市黄浦区中山东一路", "121.4900", "31.2400", 0, 100, false, "全天", "上海;免费;夜景"),
                p("sh-yu", "豫园", "attraction", "上海市黄浦区福佑路168号", "121.4920", "31.2270", 40, 100, false, "09:00-16:30", "上海;江南园林"),
                p("sh-nanjing", "南京路步行街", "attraction", "上海市黄浦区南京东路", "121.4840", "31.2380", 0, 90, false, "全天", "上海;免费"),
                p("sh-wukang", "武康路历史风貌区", "attraction", "上海市徐汇区武康路", "121.4375", "31.2065", 0, 110, false, "全天", "上海;免费;CityWalk"),
                p("sh-museum", "上海博物馆（人民广场馆）", "attraction", "上海市黄浦区人民大道201号", "121.4750", "31.2300", 0, 140, true, "09:00-17:00", "上海;室内;雨天替补;免费"),
                p("sh-natural", "上海自然博物馆", "attraction", "上海市静安区北京西路510号", "121.4628", "31.2372", 30, 130, true, "09:00-17:00", "上海;室内;雨天替补"),
                p("sh-psa", "上海当代艺术博物馆", "attraction", "上海市黄浦区苗江路678号", "121.4978", "31.2015", 0, 120, true, "11:00-19:00", "上海;室内;雨天替补;免费"),
                p("sh-food-xiaolong", "南翔馒头店（豫园店）", "food", "上海市黄浦区豫园路85号", "121.4925", "31.2275", 65, 45, true, "09:00-20:30", "上海;小笼包"),
                p("sh-food-lanxin", "兰心餐厅（进贤路店）", "food", "上海市黄浦区进贤路130号", "121.4615", "31.2225", 105, 65, true, "11:00-21:00", "上海;本帮菜"),
                p("sh-food-dahuchun", "大壶春生煎（四川中路店）", "food", "上海市黄浦区四川中路136号", "121.4885", "31.2345", 40, 40, true, "07:00-20:00", "上海;生煎老字号"),
                p("sh-food-renhe", "人和馆（肇嘉浜路店）", "food", "上海市徐汇区肇嘉浜路407号", "121.4545", "31.2035", 135, 70, true, "11:00-21:30", "上海;蟹粉拌饭"),
                p("sh-hotel-eco", "人民广场轻居青旅酒店", "hotel", "上海市黄浦区西藏中路", "121.4765", "31.2355", 330, 0, true, "全天", "上海;经济型"),
                p("sh-hotel-mid", "外滩精选美居酒店", "hotel", "上海市黄浦区江西中路", "121.4860", "31.2390", 650, 0, true, "全天", "上海;舒适型"),
                p("sh-hotel-lux", "上海和平饭店", "hotel", "上海市黄浦区南京东路20号", "121.4905", "31.2405", 1980, 0, true, "全天", "上海;豪华型")
        );
    }

    /**
     * 覆盖 IntentRouterNode 中列出的其余常见旅游城市，保证无高德 Key 演示时不会产出空日程。
     */
    private static List<PoiCandidate> moreCities() {
        List<PoiCandidate> list = new ArrayList<>();
        addCityPack(list, "nj", "南京", "118.7969", "32.0603",
                "夫子庙秦淮风光带", 0, "中山陵风景区", 0, "玄武湖公园", 0,
                "南京博物院", 0, "六朝博物馆", 30,
                "南京大牌档", 80, "李记清真馆", 45, 300, 560);
        addCityPack(list, "sz", "苏州", "120.6196", "31.2994",
                "拙政园", 80, "平江路历史街区", 0, "寒山寺", 20,
                "苏州博物馆（本馆）", 0, "苏州丝绸博物馆", 0,
                "得月楼", 110, "哑巴生煎", 40, 290, 580);
        addCityPack(list, "cq", "重庆", "106.5516", "29.5630",
                "洪崖洞民俗风貌区", 0, "解放碑步行街", 0, "李子坝轻轨观景台", 0,
                "重庆中国三峡博物馆", 0, "重庆自然博物馆", 0,
                "佩姐老火锅", 115, "花市豌杂面", 30, 260, 520);
        addCityPack(list, "gz", "广州", "113.2644", "23.1291",
                "沙面历史文化街区", 0, "广州塔广场", 0, "永庆坊", 0,
                "广东省博物馆", 0, "南越王博物院", 10,
                "点都德早茶", 95, "银记肠粉店", 35, 300, 580);
        addCityPack(list, "szx", "深圳", "114.0579", "22.5431",
                "深圳湾公园", 0, "莲花山公园", 0, "南头古城", 0,
                "深圳博物馆", 0, "深圳市当代艺术与城市规划馆", 0,
                "润园四季椰子鸡", 120, "蘩楼早茶", 90, 320, 620);
        addCityPack(list, "qd", "青岛", "120.3826", "36.0671",
                "栈桥海滨", 0, "八大关风景区", 0, "信号山公园", 10,
                "青岛啤酒博物馆", 60, "青岛市博物馆", 0,
                "船歌鱼水饺", 90, "开海红岛海鲜", 130, 280, 540);
        addCityPack(list, "dl", "大理", "100.2257", "25.5916",
                "大理古城", 0, "洱海生态廊道", 0, "喜洲古镇", 0,
                "大理州博物馆", 0, "大理白族扎染博物馆", 30,
                "段公子特色白族菜", 85, "再回首凉鸡米线", 35, 260, 540);
        addCityPack(list, "lj", "丽江", "100.2330", "26.8721",
                "丽江古城四方街", 0, "束河古镇", 0, "黑龙潭公园", 0,
                "丽江市博物院", 0, "纳西东巴文化博物馆", 30,
                "阿妈意纳西饮食院", 90, "腊排骨火锅", 95, 260, 560);
        addCityPack(list, "gl", "桂林", "110.2991", "25.2742",
                "象鼻山景区", 0, "东西巷与逍遥楼", 0, "两江四湖步道", 0,
                "桂林博物馆", 0, "桂林美术馆", 0,
                "椿记烧鹅", 95, "老东江米粉", 25, 240, 480);
        addCityPack(list, "cs", "长沙", "112.9388", "28.2282",
                "橘子洲景区", 0, "岳麓山风景名胜区", 0, "坡子街太平老街", 0,
                "湖南博物院", 0, "谢子龙影像艺术馆", 50,
                "笨萝卜浏阳菜馆", 75, "茶颜悦色与臭豆腐", 40, 260, 500);
        addCityPack(list, "wh", "武汉", "114.3054", "30.5931",
                "黄鹤楼公园", 70, "东湖绿道", 0, "江汉路步行街", 0,
                "湖北省博物馆", 0, "武汉美术馆", 0,
                "靓靓蒸虾", 120, "蔡林记热干面", 30, 260, 520);
        addCityPack(list, "km", "昆明", "102.8329", "24.8801",
                "翠湖公园", 0, "滇池海埂大坝", 0, "昆明老街", 0,
                "云南省博物馆", 0, "云南陆军讲武堂旧址", 0,
                "建新园过桥米线", 55, "蔼若春汽锅鸡", 90, 250, 480);
        addCityPack(list, "sy", "三亚", "109.5119", "18.2528",
                "亚龙湾海滩", 0, "天涯海角游览区", 0, "椰梦长廊", 0,
                "三亚市博物馆", 0, "亚特兰蒂斯失落的空间水族馆", 168,
                "嗲嗲的椰子鸡", 120, "第一市场海鲜加工", 140, 320, 680);
        addCityPack(list, "ls", "拉萨", "91.1409", "29.6456",
                "布达拉宫广场", 0, "八廓街", 0, "罗布林卡", 60,
                "西藏博物馆", 0, "西藏牦牛博物馆", 0,
                "玛吉阿米藏餐", 105, "光明港琼甜茶馆", 30, 280, 560);
        return list;
    }

    private static void addCityPack(List<PoiCandidate> list, String prefix, String city,
                                    String baseLng, String baseLat,
                                    String out1, int out1Cost, String out2, int out2Cost, String out3, int out3Cost,
                                    String in1, int in1Cost, String in2, int in2Cost,
                                    String food1, int food1Cost, String food2, int food2Cost,
                                    int ecoHotelCost, int midHotelCost) {
        double lng = Double.parseDouble(baseLng);
        double lat = Double.parseDouble(baseLat);
        list.add(p(prefix + "-a1", out1, "attraction", city + "市核心景区", fmt(lng - 0.015), fmt(lat + 0.010), out1Cost, 150, false, "08:00-18:00", city + ";核心景点"));
        list.add(p(prefix + "-a2", out2, "attraction", city + "市中心片区", fmt(lng + 0.010), fmt(lat - 0.008), out2Cost, 120, false, "全天", city + ";人文街区"));
        list.add(p(prefix + "-a3", out3, "attraction", city + "市风景片区", fmt(lng + 0.025), fmt(lat + 0.012), out3Cost, 120, false, "全天", city + ";慢游"));
        list.add(p(prefix + "-in1", in1, "attraction", city + "市文化大道", fmt(lng - 0.005), fmt(lat + 0.018), in1Cost, 120, true, "09:00-17:00", city + ";室内;雨天替补"));
        list.add(p(prefix + "-in2", in2, "attraction", city + "市艺术街区", fmt(lng + 0.016), fmt(lat - 0.014), in2Cost, 110, true, "09:00-17:00", city + ";室内;雨天替补"));
        list.add(p(prefix + "-f1", food1, "food", city + "市美食街", fmt(lng + 0.004), fmt(lat + 0.003), food1Cost, 60, true, "10:30-21:30", city + ";地道风味"));
        list.add(p(prefix + "-f2", food2, "food", city + "市老城区", fmt(lng - 0.008), fmt(lat - 0.005), food2Cost, 45, true, "09:00-21:00", city + ";人气小吃"));
        list.add(p(prefix + "-h1", city + "精选经济酒店", "hotel", city + "市地铁沿线", fmt(lng - 0.003), fmt(lat - 0.004), ecoHotelCost, 0, true, "全天", city + ";经济型"));
        list.add(p(prefix + "-h2", city + "中心舒适酒店", "hotel", city + "市商业中心", fmt(lng + 0.006), fmt(lat + 0.005), midHotelCost, 0, true, "全天", city + ";舒适型"));
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.4f", v);
    }
}
