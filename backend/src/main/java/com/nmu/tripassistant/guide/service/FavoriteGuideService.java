package com.nmu.tripassistant.guide.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.nmu.tripassistant.common.exception.BizException;
import com.nmu.tripassistant.guide.entity.PoiGuideFavorite;
import com.nmu.tripassistant.guide.mapper.PoiGuideFavoriteMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class FavoriteGuideService {

    private static final BigDecimal MIN_LNG = new BigDecimal("-180");
    private static final BigDecimal MAX_LNG = new BigDecimal("180");
    private static final BigDecimal MIN_LAT = new BigDecimal("-90");
    private static final BigDecimal MAX_LAT = new BigDecimal("90");

    private final PoiGuideFavoriteMapper mapper;

    public FavoriteGuideService(PoiGuideFavoriteMapper mapper) {
        this.mapper = mapper;
    }

    public List<PoiGuideFavorite> favorites(Long userId) {
        return mapper.selectList(new LambdaQueryWrapper<PoiGuideFavorite>()
                .eq(PoiGuideFavorite::getKind, "FAVORITE")
                .eq(PoiGuideFavorite::getUserId, userId)
                .orderByDesc(PoiGuideFavorite::getCreatedAt));
    }

    public PoiGuideFavorite addFavorite(Long userId, PoiGuideFavorite body) {
        if (body == null || blank(body.getTitle())) {
            throw new BizException(400, "请提供收藏景点名称");
        }
        validateCoords(body.getLng(), body.getLat());
        String city = blank(body.getCity()) ? "未指定" : trim(body.getCity(), 64);
        String title = trim(body.getTitle(), 128);
        String poiId = blank(body.getPoiId()) ? null : trim(body.getPoiId(), 64);

        LambdaQueryWrapper<PoiGuideFavorite> dupQuery = new LambdaQueryWrapper<PoiGuideFavorite>()
                .eq(PoiGuideFavorite::getKind, "FAVORITE")
                .eq(PoiGuideFavorite::getUserId, userId);
        if (poiId != null) {
            dupQuery.eq(PoiGuideFavorite::getPoiId, poiId);
        } else {
            dupQuery.eq(PoiGuideFavorite::getCity, city).eq(PoiGuideFavorite::getTitle, title);
        }
        PoiGuideFavorite existing = mapper.selectOne(dupQuery.last("LIMIT 1"));
        if (existing != null) {
            return existing;
        }

        PoiGuideFavorite row = new PoiGuideFavorite();
        row.setKind("FAVORITE");
        row.setUserId(userId);
        row.setCity(city);
        row.setTitle(title);
        row.setPoiId(poiId);
        row.setLng(body.getLng());
        row.setLat(body.getLat());
        row.setContent(trim(body.getContent(), 2000));
        row.setTags(trim(body.getTags(), 256));
        row.setIndoor(body.getIndoor() == null ? 0 : (body.getIndoor() == 1 ? 1 : 0));
        row.setCreatedAt(LocalDateTime.now());
        mapper.insert(row);
        return row;
    }

    public void removeFavorite(Long userId, Long id) {
        PoiGuideFavorite row = mapper.selectById(id);
        if (row == null || !"FAVORITE".equals(row.getKind()) || !userId.equals(row.getUserId())) {
            throw new BizException(404, "收藏不存在");
        }
        mapper.deleteById(id);
    }

    public List<PoiGuideFavorite> guides(String city) {
        LambdaQueryWrapper<PoiGuideFavorite> q = new LambdaQueryWrapper<PoiGuideFavorite>()
                .eq(PoiGuideFavorite::getKind, "GUIDE")
                .orderByAsc(PoiGuideFavorite::getCity)
                .orderByDesc(PoiGuideFavorite::getId);
        if (city != null && !city.isBlank()) {
            q.eq(PoiGuideFavorite::getCity, city.trim());
        }
        return mapper.selectList(q);
    }

    public PoiGuideFavorite saveGuide(PoiGuideFavorite body) {
        if (body == null || blank(body.getCity()) || blank(body.getTitle())) {
            throw new BizException(400, "攻略的城市与标题不能为空");
        }
        validateCoords(body.getLng(), body.getLat());
        String city = trim(body.getCity(), 64);
        String title = trim(body.getTitle(), 128);
        String poiId = blank(body.getPoiId()) ? null : trim(body.getPoiId(), 64);
        String content = trim(body.getContent(), 2000);
        String tags = trim(body.getTags(), 256);
        int indoor = body.getIndoor() != null && body.getIndoor() == 1 ? 1 : 0;

        if (body.getId() == null) {
            PoiGuideFavorite row = new PoiGuideFavorite();
            row.setKind("GUIDE");
            row.setUserId(null);
            row.setCity(city);
            row.setTitle(title);
            row.setPoiId(poiId);
            row.setLng(body.getLng());
            row.setLat(body.getLat());
            row.setContent(content);
            row.setTags(tags);
            row.setIndoor(indoor);
            row.setCreatedAt(LocalDateTime.now());
            mapper.insert(row);
            return row;
        }

        int updated = mapper.update(null, new LambdaUpdateWrapper<PoiGuideFavorite>()
                .eq(PoiGuideFavorite::getId, body.getId())
                .eq(PoiGuideFavorite::getKind, "GUIDE")
                .set(PoiGuideFavorite::getUserId, null)
                .set(PoiGuideFavorite::getCity, city)
                .set(PoiGuideFavorite::getTitle, title)
                .set(PoiGuideFavorite::getPoiId, poiId)
                .set(PoiGuideFavorite::getLng, body.getLng())
                .set(PoiGuideFavorite::getLat, body.getLat())
                .set(PoiGuideFavorite::getContent, content)
                .set(PoiGuideFavorite::getTags, tags)
                .set(PoiGuideFavorite::getIndoor, indoor));
        if (updated == 0) {
            throw new BizException(404, "指定城市攻略不存在");
        }
        return mapper.selectById(body.getId());
    }

    public void deleteGuide(Long id) {
        int deleted = mapper.delete(new LambdaQueryWrapper<PoiGuideFavorite>()
                .eq(PoiGuideFavorite::getId, id)
                .eq(PoiGuideFavorite::getKind, "GUIDE"));
        if (deleted == 0) {
            throw new BizException(404, "指定城市攻略不存在");
        }
    }

    private void validateCoords(BigDecimal lng, BigDecimal lat) {
        if ((lng == null) != (lat == null)) {
            throw new BizException(400, "经度与纬度必须同时填写或同时留空");
        }
        if (lng != null) {
            if (lng.compareTo(MIN_LNG) < 0 || lng.compareTo(MAX_LNG) > 0) {
                throw new BizException(400, "经度须在 -180 到 180 之间");
            }
            if (lat.compareTo(MIN_LAT) < 0 || lat.compareTo(MAX_LAT) > 0) {
                throw new BizException(400, "纬度须在 -90 到 90 之间");
            }
        }
    }

    private boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private String trim(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
