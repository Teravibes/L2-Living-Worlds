param([string]$BuildDirectory = '', [switch]$SkipBuild)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
if (!$BuildDirectory) { $BuildDirectory = Join-Path (Split-Path $project -Parent) 'build/protocol' }
$BuildDirectory = [IO.Path]::GetFullPath($BuildDirectory)
if (!$SkipBuild) {
    & ant -f (Join-Path $project 'build.xml') "-Dbuild=$BuildDirectory" jar
    if ($LASTEXITCODE -ne 0) { throw 'Protocol test build failed' }
}
$classes = Join-Path $BuildDirectory 'test-classes'
New-Item -ItemType Directory -Path $classes -Force | Out-Null
$jars = @(Get-ChildItem (Join-Path $project 'dist/libs') -Filter '*.jar' | Where-Object Name -NotLike '*sources*' | ForEach-Object FullName)
$classpath = (@($classes, (Join-Path $BuildDirectory 'bin')) + $jars) -join ';'
$sources = @(Get-ChildItem (Join-Path $PSScriptRoot 'protocol') -Filter '*.java' | ForEach-Object FullName)
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/targets/Self.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/AttackTrait.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/DefenceTrait.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/DispelBySlot.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/KnockBack.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/Stun.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/HealOverTime.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/Heal.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/items/EnchantScrolls.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/TalismanSlot.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/JewelSlot.java'
$sources += Join-Path $project 'dist/game/data/scripts/handlers/skill/effects/AbsorbDamage.java'
& javac -proc:none -encoding UTF-8 -cp $classpath -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw 'Protocol tests did not compile' }
$tests = @(
    'org.l2jmobius.gameserver.network.protocol.classic110.P110KnockDownTest',
    'P110RaidStatusTest',
    'P110PetTest',
    'P110PartyMatchingTest',
    'P110SchemeBufferLayoutTest',
    'P110CastleTest',
    'P110PCCafeTest',
    'P110LearnSkillsTest', 'P110SkillWindowTest',
    'P110ConnectionsTest',
    'P110SkillEnchantTest', 'P110EnchantedSkillTest',
    'P110EnchantTest', 'P110EnchantSupportTest',
    'P110AugmentationTest',
    'P110AugmentationItemTest',
    'P110ServerRulesTest',
    'P110SmallWindowTest',
    'P110FriendManagerTest',
    'P110OlympiadTest',
    'P110FriendInviteTest',
    'org.l2jmobius.gameserver.network.protocol.classic110.P110MountTest',
    'P110ManorTest',
    'P110UnequipDragTest',
    'P110GearSlotsTest',
    'P110BroochSlotsTest',
    'P110GmMenuTest',
    'P110Nov30Test',
    'P110RaidPaginationTest',
    'P110CombatStatsTest', 'P110JewelEffectsTest',
    'P110MacroLifecycleTest',
    'P110SocialMacroTest',
    'P110PotionLifecycleTest',
    'P110SkillRegenTest',
    'P110MultisellTest', 'P110NpcMultisellTest', 'P110BotCraftShopTest',
    'P110InventoryOrderTest', 'P110ItemLinkTest', 'P110InventoryWeightTest', 'P110AdenaCountTest', 'P110StoreCancelTest', 'P110StoreSelectionTest',
    'org.l2jmobius.gameserver.network.protocol.classic110.P110DamageTextTest',
    'org.l2jmobius.gameserver.network.protocol.classic110.P110DamageNativeTest',
    'P110RestartPointTest',
    'P110VehicleTest',
    'P110InterludeCompatibilityTest', 'LoginProtocolCompatibilityTest', 'P110LoginConfigTest',
    'P110RoutingTest', 'P110SpawnHeadingTest', 'P110GameplayWireTest', 'P110AdminTutorialTest', 'P110WarehouseTest',
    'P110RecommendationTest', 'P110ShortcutInputTest', 'P110ShortcutRegistrationTest',
    'P110AutoShotsTest', 'P110BoardLayoutTest', 'P110CommunityBoardTest', 'P110NpcShopTest', 'P110TransactionInputTest', 'P110ActionCatalogTest', 'P110OfflineShopTest', 'P110InventoryLifecycleTest', 'P110StoreInputTest',
    'P110ClanHallTest', 'P110ClanTest', 'P110ClanInputTest', 'P110ClanWarehouseTest', 'P110FamilyStateTest', 'P110PartySpelledTest', 'P110CrestTest', 'P110WorldRequestsTest', 'P110CrystallizeTest', 'P110CombineTest',
    'P110ClanHallTest', 'P110ClanTest', 'P110ClanInputTest', 'P110ClanWarehouseTest', 'P110FamilyStateTest', 'P110PartySpelledTest', 'P110CrestTest', 'P110WorldRequestsTest', 'P110CrystallizeTest', 'P110EnsoulTest',
    'P110TargetEffectsTest', 'P110EffectTest',
    'org.l2jmobius.gameserver.network.protocol.classic110.P110CombatRecipientTest',
    'org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest',
    'org.l2jmobius.gameserver.network.protocol.classic110.P110ClassicLookTest',
    'org.l2jmobius.gameserver.network.protocol.classic110.P110ActorTest',
    'org.l2jmobius.gameserver.communitybbs.gm.P110GmPanelTest',
    'org.l2jmobius.gameserver.network.protocol.classic110.P110AuthWireTest'
)
Push-Location (Join-Path $project 'dist/game')
try {
    & java -cp $classes org.l2jmobius.gameserver.network.P110PackagedRuntimeTest (Join-Path $BuildDirectory 'dist/libs')
    if ($LASTEXITCODE -ne 0) { throw 'Packaged server runtime linkage failed' }
    & java -cp $classpath org.l2jmobius.gameserver.network.InterludeWireFixtures (Join-Path $PSScriptRoot 'protocol/fixtures/interlude-746.txt')
    if ($LASTEXITCODE -ne 0) { throw 'Interlude wire fixtures failed' }
    foreach ($test in $tests) {
        $main = if ($test.StartsWith('org.')) { $test } else { "org.l2jmobius.gameserver.network.$test" }
        & java -cp $classpath $main
        if ($LASTEXITCODE -ne 0) { throw "Protocol suite failed: $test" }
    }
} finally { Pop-Location }
Write-Output 'All Classic/Interlude protocol suites passed.'
