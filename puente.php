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
if (!function_exists('curl_init')) cortar(500, 'puente: el hosting no tiene activada la extension curl de PHP ' . PHP_VERSION);

$metodo = $_SERVER['REQUEST_METHOD'];
if (!in_array($metodo, ['GET', 'HEAD', 'POST', 'PATCH', 'PUT', 'DELETE'], true)) cortar(405, 'metodo no permitido');

$ruta = isset($_SERVER['PATH_INFO']) ? $_SERVER['PATH_INFO'] : '';
if (!preg_match('#^/(rest/v1/|auth/v1/|functions/v1/ubicacion$)[A-Za-z0-9_\-./]*$#', $ruta) || strpos($ruta, '..') !== false) {
    cortar(404, 'no existe');
}
$consulta = isset($_SERVER['QUERY_STRING']) ? $_SERVER['QUERY_STRING'] : '';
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
$envio = ['Expect:'];
foreach ($pasan as $n) {
    if (isset($recibidos[$n]) && $recibidos[$n] !== '') $envio[] = $n . ': ' . str_replace(["\r", "\n"], '', $recibidos[$n]);
}

$cuerpo = file_get_contents('php://input', false, null, 0, 5000001);
if (strlen($cuerpo) > 5000000) cortar(413, 'demasiado grande');

$respuesta = [];
$c = curl_init($url);
curl_setopt_array($c, [
    CURLOPT_CUSTOMREQUEST => $metodo,
    CURLOPT_HTTPHEADER => $envio,
    CURLOPT_RETURNTRANSFER => true,
    CURLOPT_FOLLOWLOCATION => false,
    CURLOPT_CONNECTTIMEOUT => 8,
    CURLOPT_TIMEOUT => 25,
    CURLOPT_NOBODY => $metodo === 'HEAD',
    CURLOPT_HEADERFUNCTION => function ($c, $linea) use (&$respuesta) {
        $p = explode(':', $linea, 2);
        if (count($p) === 2) $respuesta[strtolower(trim($p[0]))] = trim($p[1]);
        return strlen($linea);
    },
]);
if ($cuerpo !== '') curl_setopt($c, CURLOPT_POSTFIELDS, $cuerpo);
$texto = curl_exec($c);
if ($texto === false) cortar(502, 'el puente no llega a Supabase');

http_response_code(curl_getinfo($c, CURLINFO_RESPONSE_CODE));
foreach (['content-type', 'content-range', 'preference-applied', 'location', 'x-supabase-api-version'] as $n) {
    if (isset($respuesta[$n])) header($n . ': ' . $respuesta[$n]);
}
echo $texto;
