package kr.mini.erp.master;

import kr.mini.erp.audit.AuditService;
import kr.mini.erp.stock.Stock;
import kr.mini.erp.stock.StockRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ItemService {
    private final ItemRepository items;
    private final StockRepository stocks;
    private final AuditService audit;

    public ItemService(ItemRepository items, StockRepository stocks, AuditService audit) {
        this.items = items; this.stocks = stocks; this.audit = audit;
    }

    /** 품목을 만들면 재고 행(수량 0)도 같이 만든다. */
    @Transactional
    public Item create(String code, String name, long standardCost) {
        Item item = items.save(new Item(code, name, standardCost));
        stocks.save(new Stock(item.getId()));
        audit.record("ITEM_CREATE", "ITEM", item.getId(), null, code + " " + name);
        return item;
    }
}
