package com.android.app.exam_app_backend.service;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import com.android.app.exam_app_backend.common.constants.AuditMessages;
import com.android.app.exam_app_backend.entity.Exam;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.exception.ResourceNotFoundException;
import com.android.app.exam_app_backend.payload.AuditLogResponse;
import com.android.app.exam_app_backend.payload.ExamReportResponse;
import com.android.app.exam_app_backend.repository.ExamRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.security.PermissionConstants;
import com.android.app.exam_app_backend.security.annotation.RequirePermission;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Service tạo báo cáo Excel (.xlsx) và PDF cho kết quả thi và nhật ký audit hệ thống.
 */
@Service
public class ReportExportService {

    private static final DateTimeFormatter DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    private static final Pattern DIACRITICS_PATTERN = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final String[] UNICODE_FONT_CANDIDATES = {
            "C:\\Windows\\Fonts\\arial.ttf",
            "C:\\Windows\\Fonts\\tahoma.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
            "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf"
    };

    private final ResultService resultService;
    private final AuditLogService auditLogService;
    private final ExamRepository examRepository;
    private final UserRepository userRepository;

    public ReportExportService(ResultService resultService,
                               AuditLogService auditLogService,
                               ExamRepository examRepository,
                               UserRepository userRepository) {
        this.resultService = resultService;
        this.auditLogService = auditLogService;
        this.examRepository = examRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_VIEW_RESULTS)
    public byte[] exportExamReportExcel(Long examId) {
        User actor = resolveCurrentActor();
        Exam exam = findExamOrThrow(examId);
        enforceExamReportOwnership(actor, exam, "EXPORT_EXCEL");

        ExamReportResponse report = resultService.viewExamReport(examId);
        byte[] bytes = buildExamReportExcel(report);

        auditLogService.log(
                actor,
                AuditLogService.ACTION_EXPORT_EXAM_REPORT,
                AppConstants.RESOURCE_EXAM,
                exam.getId(),
                AuditResult.allow,
                "Xuất báo cáo kết quả đề thi " + safeString(exam.getTitle()) + " ra Excel (.xlsx)",
                "Exported exam report to Excel",
                AuditMessages.meta("examId", exam.getId(), "format", "XLSX", "rowCount",
                        report.getResults() == null ? 0 : report.getResults().size())
        );
        return bytes;
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_VIEW_RESULTS)
    public byte[] exportExamReportPdf(Long examId) {
        User actor = resolveCurrentActor();
        Exam exam = findExamOrThrow(examId);
        enforceExamReportOwnership(actor, exam, "EXPORT_PDF");

        ExamReportResponse report = resultService.viewExamReport(examId);
        byte[] bytes = buildExamReportPdf(report);

        auditLogService.log(
                actor,
                AuditLogService.ACTION_EXPORT_EXAM_REPORT,
                AppConstants.RESOURCE_EXAM,
                exam.getId(),
                AuditResult.allow,
                "Xuất báo cáo kết quả đề thi " + safeString(exam.getTitle()) + " ra PDF",
                "Exported exam report to PDF",
                AuditMessages.meta("examId", exam.getId(), "format", "PDF", "rowCount",
                        report.getResults() == null ? 0 : report.getResults().size())
        );
        return bytes;
    }

    @Transactional
    @RequirePermission(PermissionConstants.AUDIT_VIEW)
    public byte[] exportAuditLogsExcel(String action, String resourceType, Long resourceId) {
        User actor = resolveCurrentActor();
        List<AuditLogResponse> logs = auditLogService.getAuditLogs(action, resourceType, resourceId);
        byte[] bytes = buildAuditLogsExcel(logs, action, resourceType, resourceId);

        auditLogService.log(
                actor,
                AuditLogService.ACTION_EXPORT_AUDIT_LOG,
                AppConstants.RESOURCE_AUTH,
                resourceId,
                AuditResult.allow,
                "Xuất nhật ký audit hệ thống ra Excel (.xlsx)",
                "Exported audit logs to Excel",
                AuditMessages.meta("format", "XLSX", "actionFilter", safeString(action),
                        "resourceTypeFilter", safeString(resourceType), "rowCount", logs.size())
        );
        return bytes;
    }

    @Transactional
    @RequirePermission(PermissionConstants.AUDIT_VIEW)
    public byte[] exportAuditLogsPdf(String action, String resourceType, Long resourceId) {
        User actor = resolveCurrentActor();
        List<AuditLogResponse> logs = auditLogService.getAuditLogs(action, resourceType, resourceId);
        byte[] bytes = buildAuditLogsPdf(logs, action, resourceType, resourceId);

        auditLogService.log(
                actor,
                AuditLogService.ACTION_EXPORT_AUDIT_LOG,
                AppConstants.RESOURCE_AUTH,
                resourceId,
                AuditResult.allow,
                "Xuất nhật ký audit hệ thống ra PDF",
                "Exported audit logs to PDF",
                AuditMessages.meta("format", "PDF", "actionFilter", safeString(action),
                        "resourceTypeFilter", safeString(resourceType), "rowCount", logs.size())
        );
        return bytes;
    }

    private User resolveCurrentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AuthenticationCredentialsNotFoundException(AppConstants.ERR_UNAUTHORIZED);
        }
        return userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
    }

    private Exam findExamOrThrow(Long examId) {
        return examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
    }

    private void enforceExamReportOwnership(User actor, Exam exam, String exportAction) {
        boolean isAdmin = actor.getUserRoles() != null && actor.getUserRoles().stream()
                .anyMatch(ur -> ur.getRole() != null
                        && ("ADMIN".equalsIgnoreCase(ur.getRole().getName())
                        || "ROLE_ADMIN".equalsIgnoreCase(ur.getRole().getName())));
        if (isAdmin) {
            return;
        }
        boolean isOwner = exam.getCreatedBy() != null && exam.getCreatedBy().getId().equals(actor.getId());
        if (!isOwner) {
            auditLogService.logSecurityAlert(
                    actor.getId(),
                    AuditLogService.ACTION_UNAUTHORIZED_ACCESS,
                    AppConstants.RESOURCE_EXAM,
                    exam.getId(),
                    AuditResult.deny,
                    AuditMessages.examDenied(actor.getUsername(), "xuất báo cáo " + exportAction + " của", exam.getTitle()),
                    "Unauthorized " + exportAction + " attempt on exam " + exam.getId(),
                    AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(), "attemptedAction", exportAction)
            );
            throw new AccessDeniedException(AppConstants.ERR_FORBIDDEN_OWNERSHIP);
        }
    }

    private byte[] buildExamReportExcel(ExamReportResponse report) {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("KetQuaThi");
            CellStyle titleStyle = createTitleStyle(workbook);
            CellStyle headerStyle = createHeaderStyle(workbook);
            CellStyle bodyStyle = createBodyStyle(workbook);

            int rowIdx = 0;
            Row titleRow = sheet.createRow(rowIdx++);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue(sanitizeSpreadsheetText("BÁO CÁO KẾT QUẢ BÀI THI"));
            titleCell.setCellStyle(titleStyle);

            rowIdx = writeKeyValueRow(sheet, rowIdx, "Mã đề thi", safeString(report.getExamCode()), bodyStyle);
            rowIdx = writeKeyValueRow(sheet, rowIdx, "Tên đề thi", safeString(report.getExamTitle()), bodyStyle);
            rowIdx = writeKeyValueRow(sheet, rowIdx, "Tổng lượt thi / Đã nộp / Đang làm",
                    zeroIfNull(report.getTotalResults()) + " / " + zeroIfNull(report.getSubmittedCount()) + " / " + zeroIfNull(report.getDoingCount()), bodyStyle);
            rowIdx = writeKeyValueRow(sheet, rowIdx, "Điểm TB / Cao nhất / Thấp nhất",
                    formatScore(report.getAverageScore()) + " / " + formatScore(report.getHighestScore()) + " / " + formatScore(report.getLowestScore()), bodyStyle);
            rowIdx = writeKeyValueRow(sheet, rowIdx, "Thời gian xuất", LocalDateTime.now().format(DATE_TIME_FORMAT), bodyStyle);
            rowIdx++;

            String[] headers = {"STT", "Mã SV", "Họ và tên", "Tài khoản", "Điểm", "Trạng thái", "Bắt đầu", "Nộp bài"};
            Row headerRow = sheet.createRow(rowIdx++);
            for (int col = 0; col < headers.length; col++) {
                Cell cell = headerRow.createCell(col);
                cell.setCellValue(headers[col]);
                cell.setCellStyle(headerStyle);
            }

            List<ExamReportResponse.StudentResult> results = report.getResults();
            if (results != null) {
                int index = 1;
                for (ExamReportResponse.StudentResult item : results) {
                    Row row = sheet.createRow(rowIdx++);
                    setNumericCell(row, 0, index++, bodyStyle);
                    setTextCell(row, 1, item.getStudentCode(), bodyStyle);
                    setTextCell(row, 2, item.getStudentName(), bodyStyle);
                    setTextCell(row, 3, item.getUsername(), bodyStyle);
                    if (item.getScore() != null) {
                        setNumericCell(row, 4, item.getScore().doubleValue(), bodyStyle);
                    } else {
                        setTextCell(row, 4, "--", bodyStyle);
                    }
                    setTextCell(row, 5, item.getStatus() != null ? item.getStatus().name() : "--", bodyStyle);
                    setTextCell(row, 6, formatDateTime(item.getStartedAt()), bodyStyle);
                    setTextCell(row, 7, formatDateTime(item.getSubmittedAt()), bodyStyle);
                }
            }

            int[] widths = {8, 16, 26, 20, 12, 16, 22, 22};
            for (int i = 0; i < widths.length; i++) {
                sheet.setColumnWidth(i, widths[i] * 256);
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Không thể tạo file Excel báo cáo đề thi", ex);
        }
    }

    private byte[] buildAuditLogsExcel(List<AuditLogResponse> logs, String action, String resourceType, Long resourceId) {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("NhatKyAudit");
            CellStyle titleStyle = createTitleStyle(workbook);
            CellStyle headerStyle = createHeaderStyle(workbook);
            CellStyle bodyStyle = createBodyStyle(workbook);

            int rowIdx = 0;
            Row titleRow = sheet.createRow(rowIdx++);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue("BÁO CÁO NHẬT KÝ AUDIT HỆ THỐNG");
            titleCell.setCellStyle(titleStyle);

            String filterSummary = "Action=" + (hasText(action) ? action : "ALL")
                    + ", Resource=" + (hasText(resourceType) ? resourceType : "ALL")
                    + (resourceId != null ? ", ResourceId=" + resourceId : "");
            rowIdx = writeKeyValueRow(sheet, rowIdx, "Bộ lọc", filterSummary, bodyStyle);
            rowIdx = writeKeyValueRow(sheet, rowIdx, "Tổng số bản ghi", String.valueOf(logs.size()), bodyStyle);
            rowIdx = writeKeyValueRow(sheet, rowIdx, "Thời gian xuất", LocalDateTime.now().format(DATE_TIME_FORMAT), bodyStyle);
            rowIdx++;

            String[] headers = {"ID", "Người thực hiện", "Hành động", "Tài nguyên", "ID TN", "Kết quả", "Mô tả", "Lý do", "Thời gian"};
            Row headerRow = sheet.createRow(rowIdx++);
            for (int col = 0; col < headers.length; col++) {
                Cell cell = headerRow.createCell(col);
                cell.setCellValue(headers[col]);
                cell.setCellStyle(headerStyle);
            }

            for (AuditLogResponse item : logs) {
                Row row = sheet.createRow(rowIdx++);
                setTextCell(row, 0, item.getId() != null ? String.valueOf(item.getId()) : "--", bodyStyle);
                setTextCell(row, 1, item.getUsername(), bodyStyle);
                setTextCell(row, 2, item.getAction(), bodyStyle);
                setTextCell(row, 3, item.getResourceType(), bodyStyle);
                setTextCell(row, 4, item.getResourceId() != null ? String.valueOf(item.getResourceId()) : "--", bodyStyle);
                setTextCell(row, 5, item.getResult(), bodyStyle);
                setTextCell(row, 6, item.getDescription(), bodyStyle);
                setTextCell(row, 7, item.getReason(), bodyStyle);
                setTextCell(row, 8, formatDateTime(item.getCreatedAt()), bodyStyle);
            }

            int[] widths = {10, 20, 26, 16, 10, 12, 42, 34, 22};
            for (int i = 0; i < widths.length; i++) {
                sheet.setColumnWidth(i, widths[i] * 256);
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Không thể tạo file Excel nhật ký audit", ex);
        }
    }

    private byte[] buildExamReportPdf(ExamReportResponse report) {
        PdfFontBundle fonts = createPdfFonts();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 28, 28, 30, 28);
            PdfWriter.getInstance(document, out);
            document.open();

            Paragraph title = new Paragraph(fonts.text("BÁO CÁO KẾT QUẢ BÀI THI"), fonts.titleFont);
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingAfter(8f);
            document.add(title);

            Paragraph meta = new Paragraph(
                    fonts.text("Mã đề: " + safeString(report.getExamCode())
                            + "  |  Tên đề: " + safeString(report.getExamTitle())
                            + "\nĐã nộp: " + zeroIfNull(report.getSubmittedCount())
                            + "  |  Đang làm: " + zeroIfNull(report.getDoingCount())
                            + "  |  Điểm TB: " + formatScore(report.getAverageScore())
                            + "  |  Cao nhất: " + formatScore(report.getHighestScore())
                            + "  |  Xuất lúc: " + LocalDateTime.now().format(DATE_TIME_FORMAT)),
                    fonts.metaFont
            );
            meta.setSpacingAfter(12f);
            document.add(meta);

            PdfPTable table = new PdfPTable(new float[]{1.0f, 2.0f, 3.2f, 2.2f, 1.4f, 1.8f, 2.5f, 2.5f});
            table.setWidthPercentage(100);
            String[] headers = {"STT", "Mã SV", "Họ và tên", "Tài khoản", "Điểm", "Trạng thái", "Bắt đầu", "Nộp bài"};
            for (String h : headers) {
                addPdfHeaderCell(table, fonts.text(h), fonts.headerFont);
            }

            List<ExamReportResponse.StudentResult> results = report.getResults();
            if (results == null || results.isEmpty()) {
                PdfPCell emptyCell = new PdfPCell(new Phrase(fonts.text("Chưa có lượt làm bài nào."), fonts.bodyFont));
                emptyCell.setColspan(headers.length);
                emptyCell.setPadding(8f);
                table.addCell(emptyCell);
            } else {
                int index = 1;
                for (ExamReportResponse.StudentResult item : results) {
                    addPdfBodyCell(table, String.valueOf(index++), fonts.bodyFont);
                    addPdfBodyCell(table, fonts.text(safeString(item.getStudentCode())), fonts.bodyFont);
                    addPdfBodyCell(table, fonts.text(safeString(item.getStudentName())), fonts.bodyFont);
                    addPdfBodyCell(table, fonts.text(safeString(item.getUsername())), fonts.bodyFont);
                    addPdfBodyCell(table, formatScore(item.getScore()), fonts.bodyFont);
                    addPdfBodyCell(table, item.getStatus() != null ? item.getStatus().name() : "--", fonts.bodyFont);
                    addPdfBodyCell(table, formatDateTime(item.getStartedAt()), fonts.bodyFont);
                    addPdfBodyCell(table, formatDateTime(item.getSubmittedAt()), fonts.bodyFont);
                }
            }

            document.add(table);
            document.close();
            return out.toByteArray();
        } catch (DocumentException | IOException ex) {
            throw new IllegalStateException("Không thể tạo file PDF báo cáo đề thi", ex);
        }
    }

    private byte[] buildAuditLogsPdf(List<AuditLogResponse> logs, String action, String resourceType, Long resourceId) {
        PdfFontBundle fonts = createPdfFonts();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 24, 24, 28, 24);
            PdfWriter.getInstance(document, out);
            document.open();

            Paragraph title = new Paragraph(fonts.text("BÁO CÁO NHẬT KÝ AUDIT HỆ THỐNG"), fonts.titleFont);
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingAfter(8f);
            document.add(title);

            String filterLine = "Action: " + (hasText(action) ? action : "ALL")
                    + "  |  Resource: " + (hasText(resourceType) ? resourceType : "ALL")
                    + (resourceId != null ? "  |  ResourceId: " + resourceId : "")
                    + "  |  Tổng bản ghi: " + logs.size()
                    + "  |  Xuất lúc: " + LocalDateTime.now().format(DATE_TIME_FORMAT);
            Paragraph meta = new Paragraph(fonts.text(filterLine), fonts.metaFont);
            meta.setSpacingAfter(12f);
            document.add(meta);

            PdfPTable table = new PdfPTable(new float[]{0.9f, 2.0f, 2.6f, 1.8f, 1.2f, 4.2f, 2.6f});
            table.setWidthPercentage(100);
            String[] headers = {"ID", "Người dùng", "Hành động", "Tài nguyên", "Kết quả", "Mô tả / Lý do", "Thời gian"};
            for (String h : headers) {
                addPdfHeaderCell(table, fonts.text(h), fonts.headerFont);
            }

            if (logs.isEmpty()) {
                PdfPCell emptyCell = new PdfPCell(new Phrase(fonts.text("Không có nhật ký audit phù hợp."), fonts.bodyFont));
                emptyCell.setColspan(headers.length);
                emptyCell.setPadding(8f);
                table.addCell(emptyCell);
            } else {
                for (AuditLogResponse item : logs) {
                    String summaryText = hasText(item.getDescription())
                            ? item.getDescription()
                            : safeString(item.getReason());
                    addPdfBodyCell(table, item.getId() != null ? String.valueOf(item.getId()) : "--", fonts.bodyFont);
                    addPdfBodyCell(table, fonts.text(safeString(item.getUsername())), fonts.bodyFont);
                    addPdfBodyCell(table, fonts.text(safeString(item.getAction())), fonts.bodyFont);
                    addPdfBodyCell(table, fonts.text(safeString(item.getResourceType())), fonts.bodyFont);
                    addPdfBodyCell(table, safeString(item.getResult()), fonts.bodyFont);
                    addPdfBodyCell(table, fonts.text(summaryText), fonts.bodyFont);
                    addPdfBodyCell(table, formatDateTime(item.getCreatedAt()), fonts.bodyFont);
                }
            }

            document.add(table);
            document.close();
            return out.toByteArray();
        } catch (DocumentException | IOException ex) {
            throw new IllegalStateException("Không thể tạo file PDF nhật ký audit", ex);
        }
    }

    private CellStyle createTitleStyle(Workbook workbook) {
        org.apache.poi.ss.usermodel.Font font = workbook.createFont();
        font.setBold(true);
        font.setFontHeightInPoints((short) 14);
        font.setColor(IndexedColors.DARK_BLUE.getIndex());
        CellStyle style = workbook.createCellStyle();
        style.setFont(font);
        return style;
    }

    private CellStyle createHeaderStyle(Workbook workbook) {
        org.apache.poi.ss.usermodel.Font font = workbook.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        CellStyle style = workbook.createCellStyle();
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.INDIGO.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        applyBorders(style);
        return style;
    }

    private CellStyle createBodyStyle(Workbook workbook) {
        CellStyle style = workbook.createCellStyle();
        applyBorders(style);
        style.setWrapText(true);
        return style;
    }

    private void applyBorders(CellStyle style) {
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
    }

    private int writeKeyValueRow(Sheet sheet, int rowIdx, String key, String value, CellStyle style) {
        Row row = sheet.createRow(rowIdx);
        setTextCell(row, 0, key, style);
        setTextCell(row, 1, value, style);
        return rowIdx + 1;
    }

    private void setTextCell(Row row, int col, String value, CellStyle style) {
        Cell cell = row.createCell(col);
        cell.setCellValue(sanitizeSpreadsheetText(value));
        cell.setCellStyle(style);
    }

    private void setNumericCell(Row row, int col, double value, CellStyle style) {
        Cell cell = row.createCell(col);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    private void addPdfHeaderCell(PdfPTable table, String text, Font font) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setBackgroundColor(new Color(79, 70, 229));
        cell.setPadding(6f);
        cell.setHorizontalAlignment(Element.ALIGN_CENTER);
        table.addCell(cell);
    }

    private void addPdfBodyCell(PdfPTable table, String text, Font font) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setPadding(5f);
        table.addCell(cell);
    }

    private PdfFontBundle createPdfFonts() {
        BaseFont unicodeBaseFont = findUnicodeBaseFont();
        if (unicodeBaseFont != null) {
            return new PdfFontBundle(
                    new Font(unicodeBaseFont, 15, Font.BOLD, new Color(30, 41, 59)),
                    new Font(unicodeBaseFont, 9.5f, Font.NORMAL, new Color(71, 85, 105)),
                    new Font(unicodeBaseFont, 9.5f, Font.BOLD, Color.WHITE),
                    new Font(unicodeBaseFont, 9f, Font.NORMAL, new Color(15, 23, 42)),
                    true
            );
        }
        return new PdfFontBundle(
                FontFactory.getFont(FontFactory.HELVETICA_BOLD, 15, new Color(30, 41, 59)),
                FontFactory.getFont(FontFactory.HELVETICA, 9.5f, new Color(71, 85, 105)),
                FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9.5f, Color.WHITE),
                FontFactory.getFont(FontFactory.HELVETICA, 9f, new Color(15, 23, 42)),
                false
        );
    }

    private BaseFont findUnicodeBaseFont() {
        for (String path : UNICODE_FONT_CANDIDATES) {
            File file = new File(path);
            if (file.exists() && file.isFile()) {
                try {
                    return BaseFont.createFont(path, BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
                } catch (DocumentException | IOException ignored) {
                    // Fallback to next candidate font
                }
            }
        }
        return null;
    }

    private static String sanitizeSpreadsheetText(String value) {
        String safe = safeString(value);
        if (safe.isEmpty() || "--".equals(safe)) {
            return safe;
        }
        char first = safe.charAt(0);
        if (first == '=' || first == '+' || first == '@' || first == '\t' || first == '\r'
                || (first == '-' && !isNumericText(safe))) {
            return "'" + safe;
        }
        return safe;
    }

    private static boolean isNumericText(String value) {
        try {
            Double.parseDouble(value);
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static String safeString(String value) {
        return value == null ? "--" : value;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static int zeroIfNull(Integer value) {
        return value == null ? 0 : value;
    }

    private static String formatScore(BigDecimal score) {
        return score == null ? "--" : score.stripTrailingZeros().toPlainString();
    }

    private static String formatDateTime(LocalDateTime dateTime) {
        return dateTime == null ? "--" : dateTime.format(DATE_TIME_FORMAT);
    }

    private static final class PdfFontBundle {
        private final Font titleFont;
        private final Font metaFont;
        private final Font headerFont;
        private final Font bodyFont;
        private final boolean unicodeSupported;

        private PdfFontBundle(Font titleFont, Font metaFont, Font headerFont, Font bodyFont, boolean unicodeSupported) {
            this.titleFont = titleFont;
            this.metaFont = metaFont;
            this.headerFont = headerFont;
            this.bodyFont = bodyFont;
            this.unicodeSupported = unicodeSupported;
        }

        private String text(String raw) {
            if (raw == null) {
                return "--";
            }
            if (unicodeSupported) {
                return raw;
            }
            String normalized = Normalizer.normalize(raw, Normalizer.Form.NFD);
            return DIACRITICS_PATTERN.matcher(normalized)
                    .replaceAll("")
                    .replace('\u0111', 'd')
                    .replace('\u0110', 'D');
        }
    }
}
