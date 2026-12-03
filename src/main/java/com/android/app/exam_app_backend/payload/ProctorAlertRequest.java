package com.android.app.exam_app_backend.payload;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ProctorAlertRequest {

    @NotBlank(message = "Nội dung cảnh báo không được để trống")
    @Size(max = 500, message = "Nội dung cảnh báo tối đa 500 ký tự")
    private String message;

    private String severity;
}
