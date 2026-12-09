ALTER TABLE `characters`
    ADD COLUMN `bonusCriticalDamage` INT NOT NULL DEFAULT 0,
    ADD COLUMN `bonusFlatAttack` INT NOT NULL DEFAULT 0,
    ADD COLUMN `bonusFlatAllStat` INT NOT NULL DEFAULT 0;
