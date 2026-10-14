package com.upscaller.task_service.controller;

import com.upscaller.task_service.service.SystemStatusService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system")
@RequiredArgsConstructor
public class SystemController {

    private final SystemStatusService statusService;

    @GetMapping("/status")
    public SystemStatusService.Status status() {
        return statusService.status();
    }
}
