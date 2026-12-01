-- Initial ledger accounts (balances stored in minor units / cents)
INSERT INTO accounts (id, owner_id, account_type, currency, balance_cents, version, created_at)
VALUES
    ('11111111-1111-1111-1111-111111111101', 'platform', 'ASSET', 'USD', 10000000, 0, NOW()),
    ('11111111-1111-1111-1111-111111111102', 'platform', 'ESCROW', 'USD', 0, 0, NOW()),
    ('11111111-1111-1111-1111-111111111103', 'platform', 'REVENUE', 'USD', 0, 0, NOW()),
    ('11111111-1111-1111-1111-111111111104', 'user-alice', 'LIABILITY', 'USD', 250000, 0, NOW()),
    ('11111111-1111-1111-1111-111111111105', 'user-bob', 'LIABILITY', 'USD', 150000, 0, NOW());

-- Three high-demand flash-sale inventory items (prices in cents)
INSERT INTO inventory_items (id, sku, name, total_stock, available_stock, price_cents, version)
VALUES
    ('22222222-2222-2222-2222-222222222201', 'FL-GPU-5090-FE', 'Apex RTX-5090 Founders Drop', 25, 25, 199900, 0),
    ('22222222-2222-2222-2222-222222222202', 'FL-KEY-MECH-01', 'Carbon75 Hall-Effect Keyboard', 50, 50, 24900, 0),
    ('22222222-2222-2222-2222-222222222203', 'FL-DAC-TUBE-99', 'Reference Dual-Mono Tube DAC', 15, 15, 89900, 0);
