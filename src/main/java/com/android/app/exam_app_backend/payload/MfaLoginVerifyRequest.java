package com.android.app.exam_app_backend.payload;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import javax.validation.constraints.NotBlank;

@Getter
@Setter
@NoArgsConstructor
public class MfaLoginVerifyRequest {
    @NotBlank(message = "mfaChallengeToken không được để trống")
    private String mfaChallengeToken;

    @NotBlank(message = "Mã OTP không được để trống")
    private String code;
}
