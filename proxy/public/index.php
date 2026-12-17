<?php
/**
 * Entry point. Point the domain's document root at this "public" folder, so
 * config.php, src/ and var/ stay outside the web root.
 */

declare(strict_types=1);

$root = dirname(__DIR__);
$config = is_file($root . '/config.php') ? require $root . '/config.php' : [];
if (!is_array($config)) {
    $config = [];
}

// The secret key may also come from the environment (Plesk: PHP settings or FPM pool).
$envKey = getenv('SPICY_LYRICS_SECRET_KEY');
if (empty($config['secret_key']) && is_string($envKey) && $envKey !== '') {
    $config['secret_key'] = $envKey;
}
$config['data_dir'] = $config['data_dir'] ?? $root . '/var';

require $root . '/src/Proxy.php';
(new SpicyProxy($config))->handle();
