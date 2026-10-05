package ru.vzljot.platform.inventory;

import java.time.Clock;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static ru.vzljot.platform.inventory.InventoryExportModels.*;

/** One local MVCC snapshot, independent of queue admission's READ COMMITTED counters. */
@Service
class InventoryExportCapture {
    final InventoryRepository inventory;final InventoryExportRepository jobs;final Clock clock;
    InventoryExportCapture(InventoryRepository inventory,InventoryExportRepository jobs,Clock clock){this.inventory=inventory;this.jobs=jobs;this.clock=clock;}
    @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.REPEATABLE_READ,readOnly=true)
    public Snapshot capture(Request request){
        var captured=clock.instant();List<InventoryModels.DeviceSummary> rows;
        if("SELECTED".equals(request.mode())){
            rows=inventory.selectedDevices(request.deviceIds());
            if(rows.size()!=request.deviceIds().size())throw InventoryExportService.error(HttpStatus.CONFLICT,"DEVICE_SELECTION_STALE","Выбор содержит прибор вне текущего снимка. Обновите список.");
        }else{
            var page=inventory.devices(request.q()==null?"":request.q(),request.type(),request.attached(),
                AttachmentState.parse(request.attachmentState(),request.attached()),null,10000,RegistryOrder.from(request.direction()),
                VerificationFilter.parse(request.verificationFrom(),request.verificationTo(),request.verificationState()));
            if(page.nextCursor()!=null)throw InventoryExportService.error(HttpStatus.UNPROCESSABLE_ENTITY,"DEVICE_EXPORT_TOO_LARGE","Экспорт ограничен 10 000 приборами; уточните фильтры.");
            rows=page.items();
        }
        return new Snapshot(captured,rows,jobs.sources(rows.stream().map(InventoryModels.DeviceSummary::id).toList()));
    }
}
