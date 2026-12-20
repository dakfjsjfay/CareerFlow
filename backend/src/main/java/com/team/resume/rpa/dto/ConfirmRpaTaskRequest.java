package com.team.resume.rpa.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 用户确认提交请求。action 当前仅支持 SUBMIT。
 */
@Data
public class ConfirmRpaTaskRequest {

    @NotBlank(message = "确认动作不能为空")
    private String action;
}
