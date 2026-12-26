package com.nmu.tripassistant.user.controller;

import com.nmu.tripassistant.agent.dto.TravelPreference;
import com.nmu.tripassistant.common.api.ApiResult;
import com.nmu.tripassistant.guide.entity.PoiGuideFavorite;
import com.nmu.tripassistant.guide.service.FavoriteGuideService;
import com.nmu.tripassistant.user.dto.AuthDtos;
import com.nmu.tripassistant.user.service.UserService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/me")
public class MeController {

    private final UserService userService;
    private final FavoriteGuideService favoriteGuideService;

    public MeController(UserService userService, FavoriteGuideService favoriteGuideService) {
        this.userService = userService;
        this.favoriteGuideService = favoriteGuideService;
    }

    @GetMapping
    public ApiResult<AuthDtos.UserProfile> me() {
        return ApiResult.ok(userService.profile());
    }

    @PutMapping("/preference")
    public ApiResult<TravelPreference> preference(@RequestBody TravelPreference preference) {
        return ApiResult.ok(userService.updatePreference(preference));
    }

    @GetMapping("/favorites")
    public ApiResult<List<PoiGuideFavorite>> favorites() {
        return ApiResult.ok(favoriteGuideService.favorites(userService.requireCurrent().getId()));
    }

    @PostMapping("/favorites")
    public ApiResult<PoiGuideFavorite> addFavorite(@RequestBody PoiGuideFavorite body) {
        return ApiResult.ok(favoriteGuideService.addFavorite(userService.requireCurrent().getId(), body));
    }

    @DeleteMapping("/favorites/{id}")
    public ApiResult<Void> removeFavorite(@PathVariable Long id) {
        favoriteGuideService.removeFavorite(userService.requireCurrent().getId(), id);
        return ApiResult.ok();
    }
}
