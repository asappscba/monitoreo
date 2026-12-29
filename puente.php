<?php
// ================================================================
// PUENTE a Supabase, para las redes que no llegan a *.supabase.co (por ejemplo, datos de Personal).
// El celular habla con asappscba.com y este archivo le pasa el pedido a Supabase y devuelve la respuesta.
//   puente.php/rest/v1/...   puente.php/auth/v1/...   puente.php/functions/v1/ubicacion
// Solo va al proyecto de abajo y solo a esas tres rutas: no sirve para entrar a otros sitios.
// No guarda nada y no tiene claves: las que hacen falta las manda la app en cada pedido.
// ================================================================
$destino = 'https://jndkxthwcihmsxdqqhei.supabase.co';

header('X-Puente: 1');
header('Cache-Control: no-store');

function cortar($codigo, $texto) {
    http_response_code($codigo);
    header('Content-Type: text/plain; charset=utf-8');
    echo $texto;
    exit;
}

// Si algo del hosting falla, decir qué (solo el mensaje de PHP, nunca datos del pedido)
ini_set('display_errors', '0');
register_shutdown_function(function () {
    $e = error_get_last();
    if ($e && in_array($e['type'], [E_ERROR, E_PARSE, E_CORE_ERROR, E_COMPILE_ERROR], true)) {
        http_response_code(500);
        echo 'puente: ' . strtok($e['message'], "\n");
    }
});
header('X-Puente-PHP: ' . PHP_MAJOR_VERSION . '.' . PHP_MINOR_VERSION);
$conCurl = function_exists('curl_exec');
$conSocket = function_exists('fsockopen');
if (!$conCurl && !$conSocket && !ini_get('allow_url_fopen')) cortar(500, 'puente: PHP ' . PHP_VERSION . ' del hosting no deja salir (curl_exec, fsockopen y allow_url_fopen apagados)');

$metodo = $_SERVER['REQUEST_METHOD'];
if (!in_array($metodo, ['GET', 'HEAD', 'POST', 'PATCH', 'PUT', 'DELETE'], true)) cortar(405, 'metodo no permitido');

$ruta = isset($_SERVER['PATH_INFO']) ? $_SERVER['PATH_INFO'] : '';
if (!preg_match('#^/(rest/v1/|auth/v1/|functions/v1/ubicacion$)[A-Za-z0-9_\-./]*$#', $ruta) || strpos($ruta, '..') !== false) {
    cortar(404, 'no existe');
}
$consulta = isset($_SERVER['QUERY_STRING']) ? $_SERVER['QUERY_STRING'] : '';
if (preg_match('#[\\s\\x00-\\x1f]#', $consulta)) cortar(400, 'pedido raro');
$url = $destino . $ruta . ($consulta !== '' ? '?' . $consulta : '');

// Encabezados que necesita Supabase. "Authorization" algunos servidores lo esconden en otra variable.
$pasan = ['apikey', 'authorization', 'content-type', 'accept', 'prefer', 'range', 'range-unit',
          'accept-profile', 'content-profile', 'x-client-info', 'x-supabase-api-version'];
$recibidos = [];
foreach ($_SERVER as $k => $v) {
    if (strpos($k, 'HTTP_') === 0) $recibidos[strtolower(str_replace('_', '-', substr($k, 5)))] = $v;
}
if (isset($_SERVER['CONTENT_TYPE'])) $recibidos['content-type'] = $_SERVER['CONTENT_TYPE'];
if (isset($_SERVER['REDIRECT_HTTP_AUTHORIZATION'])) $recibidos['authorization'] = $_SERVER['REDIRECT_HTTP_AUTHORIZATION'];
if (function_exists('getallheaders')) {
    foreach (getallheaders() as $k => $v) $recibidos[strtolower($k)] = $v;
}
$envio = ['Connection: close'];
foreach ($pasan as $n) {
    if (isset($recibidos[$n]) && $recibidos[$n] !== '') $envio[] = $n . ': ' . str_replace(["\r", "\n"], '', $recibidos[$n]);
}

$cuerpo = file_get_contents('php://input', false, null, 0, 5000001);
if (strlen($cuerpo) > 5000000) cortar(413, 'demasiado grande');

$estado = 502;
$respuesta = [];
$anotar = function ($linea) use (&$estado, &$respuesta) {
    if (preg_match('#^HTTP/\S+\s+(\d{3})#', $linea, $m)) { $estado = (int) $m[1]; return; }
    $p = explode(':', $linea, 2);
    if (count($p) === 2) $respuesta[strtolower(trim($p[0]))] = trim($p[1]);
};

if ($conCurl) {
    $c = curl_init($url);
    curl_setopt_array($c, [
        CURLOPT_CUSTOMREQUEST => $metodo,
        CURLOPT_HTTPHEADER => $envio,
        CURLOPT_RETURNTRANSFER => true,
        CURLOPT_FOLLOWLOCATION => false,
        CURLOPT_CONNECTTIMEOUT => 8,
        CURLOPT_TIMEOUT => 25,
        CURLOPT_NOBODY => $metodo === 'HEAD',
        CURLOPT_HEADERFUNCTION => function ($c, $linea) use ($anotar) { $anotar($linea); return strlen($linea); },
    ]);
    if ($cuerpo !== '') curl_setopt($c, CURLOPT_POSTFIELDS, $cuerpo);
    $texto = curl_exec($c);
    if ($texto === false) cortar(502, 'el puente no llega a Supabase');
} elseif ($conSocket) {
    // El soporte del hosting indica que en PHP 8.3 está habilitado fsockopen. Se habla HTTP 1.0 (sin partes "chunked")
    // y el certificado de Supabase se verifica igual que con curl.
    $host = parse_url($destino, PHP_URL_HOST);
    $f = @fsockopen('ssl://' . $host, 443, $numero, $error, 8);
    if (!$f) cortar(502, 'el puente no llega a Supabase');
    stream_set_timeout($f, 25);
    $pedido = $metodo . ' ' . $ruta . ($consulta !== '' ? '?' . $consulta : '') . " HTTP/1.0\r\nHost: " . $host . "\r\n"
        . implode("\r\n", $envio) . "\r\n"
        . ($cuerpo !== '' || in_array($metodo, ['POST', 'PATCH', 'PUT'], true) ? 'Content-Length: ' . strlen($cuerpo) . "\r\n" : '')
        . "\r\n" . $cuerpo;
    for ($mandado = 0; $mandado < strlen($pedido); $mandado += $n) {
        $n = fwrite($f, substr($pedido, $mandado));
        if (!$n) cortar(502, 'el puente no llega a Supabase');
    }
    $todo = stream_get_contents($f);
    fclose($f);
    $corte = $todo === false ? false : strpos($todo, "\r\n\r\n");
    if ($corte === false) cortar(502, 'el puente no llega a Supabase');
    foreach (explode("\r\n", substr($todo, 0, $corte)) as $linea) $anotar($linea);
    $texto = (string) substr($todo, $corte + 4);
} else {
    $contexto = stream_context_create(['http' => [
        'method' => $metodo,
        'header' => implode("\r\n", $envio),
        'content' => $cuerpo,
        'protocol_version' => 1.1,
        'follow_location' => 0,
        'ignore_errors' => true,     // los errores de Supabase (401, 400…) se devuelven tal cual
        'timeout' => 25,
    ]]);
    $texto = @file_get_contents($url, false, $contexto);
    if ($texto === false || empty($http_response_header)) cortar(502, 'el puente no llega a Supabase');
    foreach ($http_response_header as $linea) $anotar($linea);
}

http_response_code($estado);
foreach (['content-type', 'content-range', 'preference-applied', 'location', 'x-supabase-api-version'] as $n) {
    if (isset($respuesta[$n])) header($n . ': ' . $respuesta[$n]);
}
echo $texto;
