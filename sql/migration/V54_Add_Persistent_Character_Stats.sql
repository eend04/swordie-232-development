ALTER TABLE `characters`
    ADD COLUMN `bonusAttackPercent` INT NOT NULL DEFAULT 0,
    ADD COLUMN `bonusMagicAttackPercent` INT NOT NULL DEFAULT 0,
    ADD COLUMN `bonusBossDamage` INT NOT NULL DEFAULT 0,
    ADD COLUMN `bonusDamage` INT NOT NULL DEFAULT 0,
    ADD COLUMN `bonusIgnoreEnemyDefense` INT NOT NULL DEFAULT 0,
    ADD COLUMN `bonusAllStatPercent` INT NOT NULL DEFAULT 0;
