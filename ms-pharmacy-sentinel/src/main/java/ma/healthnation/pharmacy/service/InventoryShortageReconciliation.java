package ma.healthnation.pharmacy.service;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Rebuilds automatic shortage signals for inventory rows that predate this feature. */
@Component
public class InventoryShortageReconciliation implements ApplicationRunner {
    private final InventoryShortageSynchronizer synchronizer;

    public InventoryShortageReconciliation(InventoryShortageSynchronizer synchronizer) {
        this.synchronizer = synchronizer;
    }

    @Override
    public void run(ApplicationArguments args) {
        synchronizer.reconcileExistingInventory();
    }
}
