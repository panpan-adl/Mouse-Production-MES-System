package com.mouse.mes.service;

import com.mouse.mes.entity.ProductionReport;
import com.mouse.mes.entity.ProductionTask;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Creates a real XLSX report from the same production data used by the MES page. */
@Service
public class ProductionReportExcelService {
    private static final Logger log = LoggerFactory.getLogger(ProductionReportExcelService.class);

    private static final String[] HEADERS = {
            "序号", "任务编号", "产品名称", "报工人", "实际完成数量",
            "合格数量", "不良数量", "报工时间", "生产说明"
    };

    public byte[] export(List<ProductionReport> reports, List<ProductionTask> tasks) {
        Map<Long, ProductionTask> taskById = new HashMap<>();
        for (ProductionTask task : tasks) {
            if (task.getId() != null) {
                taskById.put(task.getId(), task);
            }
        }

        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("生产报工");
            CellStyle headerStyle = createHeaderStyle(workbook);
            CellStyle dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));

            Row header = sheet.createRow(0);
            for (int column = 0; column < HEADERS.length; column++) {
                Cell cell = header.createCell(column);
                cell.setCellValue(HEADERS[column]);
                cell.setCellStyle(headerStyle);
            }

            for (int index = 0; index < reports.size(); index++) {
                ProductionReport report = reports.get(index);
                ProductionTask task = taskById.get(report.getTaskId());
                Row row = sheet.createRow(index + 1);
                setNumber(row, 0, index + 1);
                setText(row, 1, task == null ? "" : task.getTaskNo());
                setText(row, 2, task == null ? "" : task.getProductName());
                setText(row, 3, report.getReportUserName());
                setNumber(row, 4, report.getReportQuantity());
                setNumber(row, 5, report.getQualifiedQuantity());
                setNumber(row, 6, report.getDefectQuantity());
                if (report.getReportTime() != null) {
                    Cell dateCell = row.createCell(7);
                    dateCell.setCellValue(report.getReportTime());
                    dateCell.setCellStyle(dateStyle);
                }
                setText(row, 8, report.getRemark());
            }

            sheet.createFreezePane(0, 1);
            sheet.setAutoFilter(new CellRangeAddress(0, Math.max(0, reports.size()), 0, HEADERS.length - 1));
            int[] widths = {8, 18, 24, 16, 16, 14, 14, 22, 40};
            for (int column = 0; column < widths.length; column++) {
                sheet.setColumnWidth(column, widths[column] * 256);
            }
            workbook.write(output);
            log.info("生产报工 Excel 导出完成，记录数={}", reports.size());
            return output.toByteArray();
        } catch (IOException e) {
            log.error("生产报工 Excel 导出失败，记录数={}", reports.size(), e);
            throw new IllegalStateException("生产报工 Excel 导出失败", e);
        }
    }

    private CellStyle createHeaderStyle(Workbook workbook) {
        CellStyle style = workbook.createCellStyle();
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
        Font font = workbook.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        style.setFont(font);
        return style;
    }

    private void setText(Row row, int column, String value) {
        if (value != null && !value.isBlank()) {
            row.createCell(column).setCellValue(value);
        }
    }

    private void setNumber(Row row, int column, Number value) {
        if (value != null) {
            row.createCell(column).setCellValue(value.doubleValue());
        }
    }
}
