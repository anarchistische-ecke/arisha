package ru.vzljot.platform.inventory;

import java.io.IOException;
import java.io.OutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import ru.vzljot.platform.inventory.InventoryModels.DeviceSummary;

/** Common immediate/durable workbook contract; formula-looking source values stay text. */
final class DeviceInventoryWorkbook {
    private static final String[] HEADERS = {"device_id", "vzljot_device_id", "name", "serial",
            "type", "modification", "last_verification_date", "next_verification_date",
            "attachment_count", "primary_address", "source_updated_at"};
    static void write(List<DeviceSummary> rows,Instant generatedAt,String scopeNote,OutputStream output,
                      IntConsumer progress,Map<String,String> provenance) throws IOException {
        var workbook=new SXSSFWorkbook(100);workbook.setCompressTempFiles(true);
        try {
            var sheet = workbook.createSheet("Приборы");
            var title = workbook.createCellStyle();
            var titleFont = workbook.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 14);
            title.setFont(titleFont);
            var header = workbook.createCellStyle();
            var headerFont = workbook.createFont();
            headerFont.setBold(true);
            header.setFont(headerFont);
            header.setFillForegroundColor(IndexedColors.PALE_BLUE.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            sheet.createRow(0).createCell(0).setCellValue("Реестр приборов Vzljot");
            sheet.getRow(0).getCell(0).setCellStyle(title);
            sheet.createRow(1).createCell(0).setCellValue(scopeNote);
            sheet.createRow(2).createCell(0).setCellValue("Экспорт UTC: " + generatedAt);
            var headerRow = sheet.createRow(4);
            for (int index = 0; index < HEADERS.length; index++) {
                var cell = headerRow.createCell(index);
                cell.setCellValue(HEADERS[index]);
                cell.setCellStyle(header);
                sheet.setColumnWidth(index, switch (index) {
                    case 0 -> 39 * 256;
                    case 2, 9 -> 48 * 256;
                    case 10 -> 29 * 256;
                    default -> 23 * 256;
                });
            }
            sheet.createFreezePane(0, 5);
            int count = 0;
            for (var device : rows) {
                count++;
                if (count % 100 == 0) progress.accept(count);
                var row = sheet.createRow(count + 4);
                text(row, 0, device.id().toString());
                row.createCell(1).setCellValue(device.vzljotDeviceId());
                text(row, 2, device.name());
                text(row, 3, device.serial());
                text(row, 4, device.type());
                text(row, 5, device.modification());
                text(row, 6, device.lastVerificationDate() == null ? null : device.lastVerificationDate().toString());
                text(row, 7, device.nextVerificationDate() == null ? null : device.nextVerificationDate().toString());
                row.createCell(8).setCellValue(device.attachmentCount());
                text(row, 9, device.primaryAddress());
                text(row, 10, device.sourceUpdatedAt() == null ? null : device.sourceUpdatedAt().toString());
            }
            sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(4, Math.max(5, count + 4), 0, HEADERS.length - 1));
            progress.accept(count);
            if (!provenance.isEmpty()) {
                var evidence=workbook.createSheet("Снимок");int index=0;
                for (var entry:new java.util.TreeMap<>(provenance).entrySet()) {
                    // Excel limits text cells to 32,767 UTF-16 characters. Source metadata can be larger.
                    var value=entry.getValue();int offset=0,part=1;
                    do {
                        int end=Math.min(value.length(),offset+32700);
                        if(end<value.length()&&Character.isHighSurrogate(value.charAt(end-1)))end--;
                        var row=evidence.createRow(index++);
                        text(row,0,entry.getKey()+(part==1?"":" ["+part+"]"));
                        text(row,1,value.substring(offset,end));offset=end;part++;
                    } while(offset<value.length());
                }
                evidence.setColumnWidth(0,28*256);evidence.setColumnWidth(1,90*256);
            }
            workbook.write(output);
        } finally {
            try {workbook.close();} finally {workbook.dispose();}
        }
    }
    private static void text(org.apache.poi.ss.usermodel.Row row,int column,String value) {
        if(value!=null) row.createCell(column).setCellValue(value);
    }
}
