package com.nmu.tripassistant.bootstrap;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.nmu.tripassistant.agent.dto.TravelPreference;
import com.nmu.tripassistant.common.util.Jsons;
import com.nmu.tripassistant.guide.entity.PoiGuideFavorite;
import com.nmu.tripassistant.guide.mapper.PoiGuideFavoriteMapper;
import com.nmu.tripassistant.user.entity.SysUser;
import com.nmu.tripassistant.user.mapper.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Component
public class DataInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final SysUserMapper userMapper;
    private final PoiGuideFavoriteMapper guideMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public DataInitializer(SysUserMapper userMapper, PoiGuideFavoriteMapper guideMapper) {
        this.userMapper = userMapper;
        this.guideMapper = guideMapper;
    }

    @Override
    public void run(String... args) {
        ensureUser("admin", "admin123", "管理员", "ADMIN");
        ensureUser("demo", "demo123", "演示旅人", "USER");
        if (guideMapper.selectCount(new LambdaQueryWrapper<PoiGuideFavorite>().eq(PoiGuideFavorite::getKind, "GUIDE")) == 0) {
            seedGuides();
        }
    }

    private void ensureUser(String username, String password, String nickname, String role) {
        Long n = userMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username));
        if (n != null && n > 0) {
            return;
        }
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPassword(encoder.encode(password));
        user.setNickname(nickname);
        user.setRole(role);
        user.setStatus(1);
        user.setPreferenceJson(Jsons.toJson(TravelPreference.defaults()));
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            log.debug("seed user {} already exists concurrently", username);
        }
    }

    private void seedGuides() {
        List<PoiGuideFavorite> rows = List.of(
                g("杭州", "西湖全线不收费，建议清晨或傍晚沿孤山与苏堤步行避开团客", "西湖风景名胜区", "hz-westlake", "120.1485", "30.2425", false, "免费,核心"),
                g("杭州", "灵隐寺需先买飞来峰门票再购香花券，雨天优先改去博物馆群", "灵隐寺", "hz-lingyin", "120.1013", "30.2408", false, "预约"),
                g("杭州", "雨天室内首选：浙江省博物馆（孤山馆区），紧邻西湖免费开放", "浙江省博物馆（孤山馆区）", "hz-zhejiang-museum", "120.1398", "30.2540", true, "室内,雨天替补"),
                g("杭州", "雨天室内备选：中国丝绸博物馆，免费参观且展陈精致", "中国丝绸博物馆", "hz-silk-museum", "120.1518", "30.2225", true, "室内,雨天替补"),
                g("成都", "大熊猫基地务必赶早场，10:30 后熊猫多回室内休息", "成都大熊猫繁育研究基地", "cd-panda", "104.1450", "30.7330", false, "早去"),
                g("成都", "雨天室内首选：成都博物馆，天府广场旁交通便利需提前预约", "成都博物馆", "cd-museum", "104.0630", "30.6590", true, "室内,雨天替补"),
                g("成都", "雨天室内备选：金沙遗址博物馆，太阳神鸟原件所在地", "金沙遗址博物馆", "cd-jinsha", "104.0125", "30.6815", true, "室内,雨天替补"),
                g("西安", "兵马俑建议早起坐地铁9号线转专线，城墙适合傍晚登楼骑行", "秦始皇帝陵博物院（兵马俑）", "xa-terracotta", "109.2780", "34.3850", true, "预约,室内"),
                g("西安", "雨天室内首选：陕西历史博物馆需提前 3 天小程序预约", "陕西历史博物馆", "xa-history", "108.9540", "34.2250", true, "室内,预约"),
                g("厦门", "鼓浪屿船票需提前在官方小程序购买，可顺路逛钢琴博物馆", "鼓浪屿风景名胜区", "xm-gulangyu", "118.0620", "24.4470", false, "船票"),
                g("北京", "故宫周一闭馆，需提前 7 天晚 8 点预约；国博同样需提前预约", "故宫博物院", "bj-gugong", "116.3970", "39.9160", false, "预约"),
                g("北京", "雨天室内首选：中国国家博物馆与首都博物馆均免费开放", "中国国家博物馆", "bj-national-museum", "116.4015", "39.9052", true, "室内,免费"),
                g("上海", "外滩夜景人流大建议错峰，豫园早场人少体验更佳", "外滩万国建筑博览群", "sh-bund", "121.4900", "31.2400", false, "夜景"),
                g("上海", "雨天室内首选：上海博物馆与上海自然博物馆地铁直达", "上海博物馆（人民广场馆）", "sh-museum", "121.4750", "31.2300", true, "室内,雨天替补")
        );
        rows.forEach(guideMapper::insert);
    }

    private PoiGuideFavorite g(String city, String content, String title, String poiId,
                               String lng, String lat, boolean indoor, String tags) {
        PoiGuideFavorite row = new PoiGuideFavorite();
        row.setKind("GUIDE");
        row.setCity(city);
        row.setTitle(title);
        row.setContent(content);
        row.setPoiId(poiId);
        row.setLng(new BigDecimal(lng));
        row.setLat(new BigDecimal(lat));
        row.setIndoor(indoor ? 1 : 0);
        row.setTags(tags);
        row.setCreatedAt(LocalDateTime.now());
        return row;
    }
}
