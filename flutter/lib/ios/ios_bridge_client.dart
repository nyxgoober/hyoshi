import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:ffmpeg_kit_flutter_new/ffmpeg_kit.dart';
import 'package:path_provider/path_provider.dart';
import 'package:serious_python/serious_python.dart';

import '../bridge/bridge_types.dart';

/// iOS: Python runs in-process (serious_python) and connects back over a
/// loopback socket (`core/hyoshi/ios.py`). Same JSON lines as desktop, plus
/// FFmpeg jobs that Python asks Dart to run.
class IosBridgeClient implements BridgeClient {
  final _progress = StreamController<String>.broadcast(sync: true);
  final _pending = <int, Completer<Object?>>{};
  Socket? _socket;
  ServerSocket? _server;
  Future<void>? _starting;
  int _nextId = 1;

  @override
  Stream<String> get progress => _progress.stream;

  @override
  Future<void> start() => _starting ??= _start();

  Future<void> _start() async {
    final server = _server = await ServerSocket.bind(InternetAddress.loopbackIPv4, 0);
    // Stops other apps on the device from posing as our Python.
    final token = newIdentifier();
    final connected = Completer<void>();

    server.listen((socket) {
      var trusted = false;
      socket
          .cast<List<int>>()
          .transform(utf8.decoder)
          .transform(const LineSplitter())
          .listen(
            (line) {
              if (trusted) {
                _onLine(line);
              } else if (_isHello(line, token) && !connected.isCompleted) {
                trusted = true;
                _socket = socket;
                connected.complete();
              } else {
                socket.destroy();
              }
            },
            onError: (Object _) => _fail(),
            onDone: () {
              if (trusted) _fail();
            },
          );
    });

    await SeriousPython.run(
      environmentVariables: {
        'HYOSHI_PORT': '${server.port}',
        'HYOSHI_TOKEN': token,
      },
      sync: false,
    );
    await connected.future.timeout(
      const Duration(seconds: 30),
      onTimeout: () => throw const BridgeException(
        'PythonNotStarted',
        'The Python backend did not start.',
      ),
    );

    final support = await getApplicationSupportDirectory();
    await _request('init', <Object?>['', '', support.path]);
  }

  bool _isHello(String line, String token) {
    try {
      final message = jsonDecode(line);
      return message is Map && message['hello'] == token;
    } on FormatException {
      return false;
    }
  }

  void _onLine(String line) {
    final Object? raw;
    try {
      raw = jsonDecode(line);
    } on FormatException {
      return;
    }
    if (raw is Map && raw['ffmpeg'] is List) {
      unawaited(_runFfmpeg(raw['job'] as int, (raw['ffmpeg'] as List).cast<String>()));
      return;
    }
    final message = BridgeMessage.parse(line);
    if (message == null) return;
    if (message.isProgress) {
      _progress.add(message.progress!);
      return;
    }
    final completer = _pending.remove(message.id);
    if (message.isError) {
      completer?.completeError(message.error!);
    } else {
      completer?.complete(message.result);
    }
  }

  Future<void> _runFfmpeg(int job, List<String> args) async {
    var code = 1;
    var log = '';
    try {
      final session = await FFmpegKit.executeWithArguments(args);
      code = (await session.getReturnCode())?.getValue() ?? 1;
      log = await session.getAllLogsAsString() ?? '';
    } catch (e) {
      log = '$e';
    }
    _socket?.writeln(jsonEncode({'ffmpeg_result': job, 'code': code, 'log': log}));
  }

  Future<Object?> _request(String method, List<Object?> params) {
    final socket = _socket;
    if (socket == null) {
      return Future.error(
        const BridgeException('NotRunning', 'The Python backend is not running.'),
      );
    }
    final id = _nextId++;
    final completer = _pending[id] = Completer<Object?>();
    socket.writeln(encodeBridgeRequest(id, method, params));
    return completer.future;
  }

  void _fail() {
    _socket = null;
    for (final completer in _pending.values) {
      completer.completeError(
        const BridgeException('PythonExited', 'The Python backend stopped.'),
      );
    }
    _pending.clear();
  }

  @override
  Future<String> call(String method, [List<Object?> params = const <Object?>[]]) async =>
      jsonEncode(await _request(method, params));

  @override
  void dispose() {
    _socket?.destroy();
    _server?.close();
    _progress.close();
  }
}
