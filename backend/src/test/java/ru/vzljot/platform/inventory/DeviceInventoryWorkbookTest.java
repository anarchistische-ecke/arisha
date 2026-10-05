package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import java.io.*;
import java.time.Instant;
import java.util.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class DeviceInventoryWorkbookTest {
    @Test void largeUnicodeProvenanceIsRetainedAcrossExcelTextCells()throws Exception{
        var value="a".repeat(32699)+"\uD83D\uDE80"+"b".repeat(35000);var output=new ByteArrayOutputStream();
        DeviceInventoryWorkbook.write(List.of(),Instant.EPOCH,"Synthetic",output,count->{},Map.of("source_versions",value));
        try(var workbook=new XSSFWorkbook(new ByteArrayInputStream(output.toByteArray()))){
            var source=workbook.getSheet("Снимок");var reconstructed=new StringBuilder();
            for(var row:source){String part=row.getCell(1).getStringCellValue();assertThat(part.length()).isLessThanOrEqualTo(32767);reconstructed.append(part);}
            assertThat(reconstructed.toString()).isEqualTo(value);assertThat(source.getLastRowNum()).isEqualTo(2);
        }
    }
}
