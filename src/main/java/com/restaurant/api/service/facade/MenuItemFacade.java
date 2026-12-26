package com.restaurant.api.service.facade;

import com.restaurant.api.exception.ErrorCode;
import com.restaurant.api.exception.ApiException;
import com.restaurant.api.service.MenuCategoryService;
import com.restaurant.api.security.RestaurantAccessGuard;
import com.restaurant.api.annotation.Facade;
import com.restaurant.api.dto.MenuItemDto;
import com.restaurant.api.entity.MenuItem;
import com.restaurant.api.mapper.MenuItemMapper;
import com.restaurant.api.service.MenuItemService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.annotation.Transactional;

@Facade
@RequiredArgsConstructor
public class MenuItemFacade {
    private final RestaurantAccessGuard accessGuard;
    private final MenuCategoryService menuCategoryService;
    private final MenuItemService menuItemService;
    private final MenuItemMapper menuItemMapper;

    @Transactional
    public MenuItemDto.Response create(MenuItemDto.CreateRequest request) {
        accessGuard.requireAccess(request.restaurantCode());
        requireCategoryOf(request.restaurantCode(), request.categoryCode());
        MenuItem menuItem = menuItemService.create(request);
        return menuItemMapper.toResponse(menuItem);
    }

    @Transactional(readOnly = true)
    public MenuItemDto.Response getByCode(String code) {
        MenuItem menuItem = menuItemService.getByCode(code);
        return menuItemMapper.toResponse(menuItem);
    }

    @Transactional(readOnly = true)
    public Page<MenuItemDto.Response> search(MenuItemDto.SearchRequest request, Pageable pageable) {
        return menuItemService.search(request, pageable)
                .map(menuItemMapper::toResponse);
    }

    @Transactional
    public MenuItemDto.Response update(String code, MenuItemDto.PatchRequest request) {
        String restaurantCode = menuItemService.getByCode(code).getRestaurantCode();
        accessGuard.requireAccess(restaurantCode);
        requireCategoryOf(restaurantCode, request.categoryCode());
        MenuItem menuItem = menuItemService.update(code, request);
        return menuItemMapper.toResponse(menuItem);
    }

    @Transactional
    public void delete(String code) {
        accessGuard.requireAccess(menuItemService.getByCode(code).getRestaurantCode());
        menuItemService.delete(code);
    }

    private void requireCategoryOf(String restaurantCode, String categoryCode) {
        if (categoryCode != null
                && !menuCategoryService.getByCode(categoryCode).getRestaurantCode().equals(restaurantCode)) {
            throw new ApiException(ErrorCode.MENU_CATEGORY_NOT_FOUND);
        }
    }
}
