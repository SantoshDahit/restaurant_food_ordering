package com.restaurant.api.service.facade;

import com.restaurant.api.exception.ErrorCode;
import com.restaurant.api.exception.ApiException;
import com.restaurant.api.service.EmployeeService;
import com.restaurant.api.security.RestaurantAccessGuard;
import com.restaurant.api.annotation.Facade;
import com.restaurant.api.dto.AttendanceDto;
import com.restaurant.api.entity.Attendance;
import com.restaurant.api.mapper.AttendanceMapper;
import com.restaurant.api.service.AttendanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.annotation.Transactional;

@Facade
@RequiredArgsConstructor
public class AttendanceFacade {
    private final RestaurantAccessGuard accessGuard;
    private final EmployeeService employeeService;
    private final AttendanceService attendanceService;
    private final AttendanceMapper attendanceMapper;

    @Transactional
    public AttendanceDto.Response create(AttendanceDto.CreateRequest request) {
        accessGuard.requireAccess(request.restaurantCode());
        if (!employeeService.getByCode(request.employeeCode()).getRestaurantCode().equals(request.restaurantCode())) {
            throw new ApiException(ErrorCode.EMPLOYEE_NOT_FOUND);
        }
        Attendance attendance = attendanceService.create(request);
        return attendanceMapper.toResponse(attendance);
    }

    @Transactional(readOnly = true)
    public AttendanceDto.Response getByCode(String code) {
        Attendance attendance = attendanceService.getByCode(code);
        accessGuard.requireAccess(attendance.getRestaurantCode());
        return attendanceMapper.toResponse(attendance);
    }

    @Transactional(readOnly = true)
    public Page<AttendanceDto.Response> search(AttendanceDto.SearchRequest request, Pageable pageable) {
        accessGuard.requireAccess(request.restaurantCode());
        return attendanceService.search(request, pageable)
                .map(attendanceMapper::toResponse);
    }

    @Transactional
    public AttendanceDto.Response update(String code, AttendanceDto.PatchRequest request) {
        accessGuard.requireAccess(attendanceService.getByCode(code).getRestaurantCode());
        Attendance attendance = attendanceService.update(code, request);
        return attendanceMapper.toResponse(attendance);
    }
}
