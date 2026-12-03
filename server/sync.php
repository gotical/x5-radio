<?php
/**
 * X5 Радио — облачный бэкап пресетов и слотов.
 *
 * Одно хранилище-«снапшот» на устройство: push перезаписывает снапшот
 * устройства, pull отдаёт его (для переноса на другой телефон —
 * сначала list, потом pull чужого device_id и импорт).
 *
 * Все запросы требуют заголовок X-Api-Key (как в index.php).
 *
 *  POST ?action=push  {device_id, device_name, payload, count}
 *  GET  ?action=list                    → [{device_id, device_name, count, updated_at}]
 *  GET  ?action=pull&device_id=X        → {device_id, device_name, payload, updated_at, count}
 *  GET  ?action=delete&device_id=X
 *
 * Файл кладётся рядом с index.php: /radionotes/api/sync.php
 * Таблица — в той же БД findings.db (WAL).
 */

header('Content-Type: application/json; charset=utf-8');

// --- конфиг (как в config.php, но без лишнего наружу) ---
$API_KEY = 'ryblab-x5radio-2026-findings-v1';
$DB_FILE = __DIR__ . '/../data/findings.db';

// --- авторизация ---
$hdr = $_SERVER['HTTP_X_API_KEY'] ?? '';
if (!hash_equals($API_KEY, (string)$hdr)) {
    http_response_code(403);
    echo json_encode(['error' => 'forbidden']);
    exit;
}

try {
    $db = new PDO('sqlite:' . $DB_FILE);
    $db->setAttribute(PDO::ATTR_ERRMODE, PDO::ERRMODE_EXCEPTION);
    $db->exec('PRAGMA journal_mode=WAL');
    $db->exec('PRAGMA busy_timeout=5000');
    $db->exec(
        'CREATE TABLE IF NOT EXISTS radio_snapshots (
            device_id TEXT PRIMARY KEY,
            device_name TEXT NOT NULL DEFAULT "",
            payload TEXT NOT NULL,
            count INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL
        )'
    );
} catch (Exception $e) {
    http_response_code(500);
    echo json_encode(['error' => 'db: ' . $e->getMessage()]);
    exit;
}

$action = $_GET['action'] ?? '';

function out($data, int $code = 200): void {
    http_response_code($code);
    echo json_encode($data, JSON_UNESCAPED_UNICODE);
    exit;
}

switch ($action) {
    case 'push': {
        $raw = file_get_contents('php://input');
        $j = json_decode($raw, true);
        if (!is_array($j) || empty($j['device_id']) || empty($j['payload'])) {
            out(['error' => 'device_id и payload обязательны'], 400);
        }
        $deviceId = substr((string)$j['device_id'], 0, 64);
        $deviceName = substr((string)($j['device_name'] ?? ''), 0, 64);
        $payload = (string)$j['payload'];
        if (strlen($payload) > 512 * 1024) out(['error' => 'payload too big'], 413);
        $count = (int)($j['count'] ?? 0);
        $now = time();
        $st = $db->prepare(
            'INSERT INTO radio_snapshots(device_id, device_name, payload, count, updated_at)
             VALUES(:d, :n, :p, :c, :t)
             ON CONFLICT(device_id) DO UPDATE SET
               device_name=:n, payload=:p, count=:c, updated_at=:t'
        );
        $st->execute([':d' => $deviceId, ':n' => $deviceName, ':p' => $payload, ':c' => $count, ':t' => $now]);
        out(['ok' => true, 'device_id' => $deviceId, 'updated_at' => $now]);
    }

    case 'list': {
        $rows = $db->query(
            'SELECT device_id, device_name, count, updated_at
             FROM radio_snapshots ORDER BY updated_at DESC'
        )->fetchAll(PDO::FETCH_ASSOC);
        out(['snapshots' => $rows]);
    }

    case 'pull': {
        $deviceId = substr((string)($_GET['device_id'] ?? ''), 0, 64);
        if ($deviceId === '') out(['error' => 'device_id обязателен'], 400);
        $st = $db->prepare(
            'SELECT device_id, device_name, payload, count, updated_at
             FROM radio_snapshots WHERE device_id = :d'
        );
        $st->execute([':d' => $deviceId]);
        $row = $st->fetch(PDO::FETCH_ASSOC);
        if (!$row) out(['error' => 'снапшот не найден'], 404);
        out($row);
    }

    case 'delete': {
        $deviceId = substr((string)($_GET['device_id'] ?? ''), 0, 64);
        if ($deviceId === '') out(['error' => 'device_id обязателен'], 400);
        $st = $db->prepare('DELETE FROM radio_snapshots WHERE device_id = :d');
        $st->execute([':d' => $deviceId]);
        out(['ok' => true]);
    }

    default:
        out(['error' => 'неизвестное action'], 400);
}
