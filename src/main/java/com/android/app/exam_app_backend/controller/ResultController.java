package com.android.app.exam_app_backend.controller;

import com.android.app.exam_app_backend.common.dto.ApiResponse;
import com.android.app.exam_app_backend.payload.ExamReportResponse;
import com.android.app.exam_app_backend.payload.ExamResultDetailResponse;
import com.android.app.exam_app_backend.payload.ExamResultResponse;
import com.android.app.exam_app_backend.payload.StudentExamResultResponse;
import com.android.app.exam_app_backend.service.ReportExportService;
import com.android.app.exam_app_backend.service.ResultService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/results")
public class ResultController {

    private static final MediaType MEDIA_TYPE_XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final ResultService resultService;
    private final ReportExportService reportExportService;

    public ResultController(ResultService resultService, ReportExportService reportExportService) {
        this.resultService = resultService;
        this.reportExportService = reportExportService;
    }

    @GetMapping("/{examId}")
    public ResponseEntity<ApiResponse<ExamResultResponse>> viewResult(@PathVariable Long examId,
                                                                      Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamResultResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Result retrieved")
                .data(resultService.viewResult(examId, authentication))
                .build());
    }

    @GetMapping("/{examId}/detail")
    public ResponseEntity<ApiResponse<ExamResultDetailResponse>> viewResultDetail(@PathVariable Long examId,
                                                                                  Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamResultDetailResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Result detail retrieved")
                .data(resultService.viewResultDetail(examId, authentication))
                .build());
    }

    @GetMapping("/students/{studentId}")
    public ResponseEntity<ApiResponse<List<StudentExamResultResponse>>> viewStudentResults(@PathVariable Long studentId,
                                                                                       Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<StudentExamResultResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Student results retrieved")
                .data(resultService.viewStudentResults(studentId, authentication))
                .build());
    }

    @GetMapping("/exams/{examId}/report")
    public ResponseEntity<ApiResponse<ExamReportResponse>> viewExamReport(@PathVariable Long examId) {
        return ResponseEntity.ok(ApiResponse.<ExamReportResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Report retrieved")
                .data(resultService.viewExamReport(examId))
                .build());
    }

    @GetMapping("/exams/{examId}/report/export/excel")
    public ResponseEntity<byte[]> exportExamReportExcel(@PathVariable Long examId) {
        byte[] bytes = reportExportService.exportExamReportExcel(examId);
        return buildAttachmentResponse(bytes, "exam-report-" + examId + ".xlsx", MEDIA_TYPE_XLSX);
    }

    @GetMapping("/exams/{examId}/report/export/pdf")
    public ResponseEntity<byte[]> exportExamReportPdf(@PathVariable Long examId) {
        byte[] bytes = reportExportService.exportExamReportPdf(examId);
        return buildAttachmentResponse(bytes, "exam-report-" + examId + ".pdf", MediaType.APPLICATION_PDF);
    }

    private ResponseEntity<byte[]> buildAttachmentResponse(byte[] bytes, String filename, MediaType mediaType) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mediaType);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build());
        headers.add("X-Content-Type-Options", "nosniff");
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @GetMapping("/results/exams/student/{studentId}")
    public ResponseEntity<ApiResponse<List<StudentExamResultResponse>>> viewStudentAllExamResults(@PathVariable Long studentId,
                                                                                                 Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<StudentExamResultResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Student all exam results retrieved")
                .data(resultService.viewStudentAllExamResults(studentId, authentication))
                .build());
    }
}