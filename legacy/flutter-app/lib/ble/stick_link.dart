// Keeps the phone paired with the stick and receives audio clips.
//
// The stick sleeps most of the time to save battery, so the link is not a
// permanently open radio connection. Instead Android's "auto connect" waits in
// the background and reconnects within a second or two whenever the stick
// wakes up and advertises.
import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/foundation.dart';
import 'package:flutter_blue_plus/flutter_blue_plus.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'protocol.dart';

enum LinkState { off, searching, waiting, connected }

class ReceivedClip {
  ReceivedClip({required this.clipId, required this.adpcm, required this.sampleRate, this.recordedAt});
  final int clipId;
  final Uint8List adpcm;
  final int sampleRate;
  final DateTime? recordedAt;
}

class _Partial {
  _Partial(this.total, this.sampleRate, this.recordedAt) : data = BytesBuilder(copy: false);
  final int total;
  final int sampleRate;
  final int recordedAt;
  final BytesBuilder data;
  int get received => data.length;
}

class StickLink extends ChangeNotifier {
  StickLink({required this.onClip});

  /// Called with each complete clip. Return normally once it is saved: the
  /// stick then deletes its copy.
  final Future<void> Function(ReceivedClip clip) onClip;

  static const _prefsKey = 'stick_remote_id';

  LinkState state = LinkState.off;
  int? battery;
  bool charging = false;
  int pendingOnStick = 0;
  String? deviceId;
  String? lastError;
  int? receivingClipId;
  double receivingProgress = 0;

  BluetoothDevice? _device;
  BluetoothCharacteristic? _rx;
  StreamSubscription? _connSub, _valueSub, _scanSub;
  final Map<int, _Partial> _partials = {};
  int? _currentClip;
  int _sinceAck = 0;
  DateTime _lastGapAck = DateTime.fromMillisecondsSinceEpoch(0);
  bool _started = false;

  Future<void> start() async {
    if (_started) return;
    _started = true;
    final prefs = await SharedPreferences.getInstance();
    deviceId = prefs.getString(_prefsKey);
    if (deviceId == null) {
      await _searchForStick();
    } else {
      await _connectTo(BluetoothDevice.fromId(deviceId!));
    }
  }

  /// Forgets the paired stick and searches again.
  Future<void> repair() async {
    final prefs = await SharedPreferences.getInstance();
    await prefs.remove(_prefsKey);
    await _connSub?.cancel();
    await _valueSub?.cancel();
    try {
      await _device?.disconnect();
    } catch (_) {}
    _device = null;
    deviceId = null;
    _started = true;
    await _searchForStick();
  }

  Future<void> _searchForStick() async {
    _set(LinkState.searching);
    await _scanSub?.cancel();
    final found = Completer<BluetoothDevice>();
    _scanSub = FlutterBluePlus.scanResults.listen((results) {
      for (final r in results) {
        if (!found.isCompleted) found.complete(r.device);
      }
    });
    // Scan in short bursts until the stick shows up (press its button to wake it).
    while (!found.isCompleted) {
      try {
        await FlutterBluePlus.adapterState.where((s) => s == BluetoothAdapterState.on).first;
        await FlutterBluePlus.startScan(
          withServices: [Guid(kServiceUuid)],
          timeout: const Duration(seconds: 15),
          androidScanMode: AndroidScanMode.lowPower,
        );
        await FlutterBluePlus.isScanning.where((s) => !s).first;
      } catch (e) {
        lastError = 'Scan failed: $e';
        notifyListeners();
      }
      if (!found.isCompleted) {
        await Future.any([found.future, Future.delayed(const Duration(seconds: 5))]);
      }
    }
    await FlutterBluePlus.stopScan();
    await _scanSub?.cancel();
    final device = await found.future;
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString(_prefsKey, device.remoteId.str);
    deviceId = device.remoteId.str;
    await _connectTo(device);
  }

  Future<void> _connectTo(BluetoothDevice device) async {
    _device = device;
    _set(LinkState.waiting);
    await _connSub?.cancel();
    _connSub = device.connectionState.listen((s) async {
      if (s == BluetoothConnectionState.connected) {
        await _onConnected(device);
      } else if (s == BluetoothConnectionState.disconnected) {
        _rx = null;
        await _valueSub?.cancel();
        _valueSub = null;
        receivingClipId = null;
        _set(LinkState.waiting);
      }
    });
    try {
      // autoConnect keeps a low-power background request open: Android
      // reconnects by itself every time the stick wakes up.
      await device.connect(license: License.nonprofit, autoConnect: true, mtu: null);
    } catch (e) {
      lastError = 'Connect failed: $e';
      notifyListeners();
    }
  }

  Future<void> _onConnected(BluetoothDevice device) async {
    try {
      try {
        await device.requestMtu(247);
      } catch (_) {}
      try {
        await device.requestConnectionPriority(connectionPriorityRequest: ConnectionPriority.high);
      } catch (_) {}
      final services = await device.discoverServices();
      final svc = services.firstWhere((s) => s.uuid == Guid(kServiceUuid));
      final tx = svc.characteristics.firstWhere((c) => c.uuid == Guid(kTxUuid));
      _rx = svc.characteristics.firstWhere((c) => c.uuid == Guid(kRxUuid));
      await _valueSub?.cancel();
      _valueSub = tx.onValueReceived.listen(_onPacket);
      device.cancelWhenDisconnected(_valueSub!);
      await tx.setNotifyValue(true);
      final now = DateTime.now().toUtc().millisecondsSinceEpoch ~/ 1000;
      await _write(cmdWithU32s(cmdTime, [now]));
      lastError = null;
      _set(LinkState.connected);
    } catch (e) {
      lastError = 'Setup failed: $e';
      notifyListeners();
    }
  }

  Future<void> _write(List<int> bytes) async {
    final rx = _rx;
    if (rx == null) return;
    try {
      await rx.write(bytes, withoutResponse: true);
    } catch (_) {
      try {
        await rx.write(bytes);
      } catch (_) {}
    }
  }

  /// Shows a short message on the stick's screen. Use "Title|details".
  Future<void> showOnStick(String text) async {
    // The stick's font is plain ASCII.
    final ascii = text.replaceAll(RegExp(r'[^\x20-\x7E|]'), '');
    final bytes = <int>[cmdStatus, ...ascii.codeUnits.take(180)];
    await _write(bytes);
  }

  void _onPacket(List<int> p) {
    if (p.isEmpty) return;
    switch (p[0]) {
      case pktStart:
        if (p.length < 17) return;
        final id = readU32(p, 1);
        final total = readU32(p, 5);
        final rate = readU32(p, 9);
        final at = readU32(p, 13);
        final existing = _partials[id];
        if (existing == null || existing.total != total) {
          _partials[id] = _Partial(total, rate, at);
        }
        _currentClip = id;
        receivingClipId = id;
        receivingProgress = (_partials[id]!.received / (total == 0 ? 1 : total));
        notifyListeners();
        _ack(id);
        break;
      case pktData:
        final id = _currentClip;
        if (id == null || p.length < 6) return;
        final part = _partials[id]!;
        final offset = readU32(p, 1);
        if (offset == part.received) {
          part.data.add(Uint8List.fromList(p.sublist(5)));
          _sinceAck++;
          final done = part.received >= part.total;
          if (_sinceAck >= 4 || done) _ack(id);
          receivingProgress = part.received / (part.total == 0 ? 1 : part.total);
          if (_sinceAck == 0) notifyListeners();
        } else if (offset > part.received) {
          // A packet went missing: ask the stick to go back (at most every 150 ms).
          final now = DateTime.now();
          if (now.difference(_lastGapAck).inMilliseconds > 150) {
            _lastGapAck = now;
            _ack(id);
          }
        }
        break;
      case pktEnd:
        if (p.length < 5) return;
        _finishClip(readU32(p, 1));
        break;
      case pktInfo:
        if (p.length < 5) return;
        battery = p[1];
        charging = p[2] == 1;
        pendingOnStick = p[3] | (p[4] << 8);
        notifyListeners();
        break;
    }
  }

  void _ack(int id) {
    _sinceAck = 0;
    final part = _partials[id];
    if (part == null) return;
    _write(cmdWithU32s(cmdAck, [id, part.received]));
  }

  Future<void> _finishClip(int id) async {
    final part = _partials[id];
    if (part == null || part.received < part.total) {
      if (part != null) _ack(id);
      return;
    }
    final bytes = part.data.toBytes();
    final clip = ReceivedClip(
      clipId: id,
      adpcm: bytes.length > part.total ? bytes.sublist(0, part.total) : bytes,
      sampleRate: part.sampleRate,
      recordedAt: part.recordedAt > 1600000000
          ? DateTime.fromMillisecondsSinceEpoch(part.recordedAt * 1000, isUtc: true).toLocal()
          : null,
    );
    receivingClipId = null;
    notifyListeners();
    try {
      await onClip(clip);
      _partials.remove(id);
      await _write(cmdWithU32s(cmdDone, [id]));
    } catch (e) {
      lastError = 'Could not save clip: $e';
      notifyListeners();
    }
  }

  void _set(LinkState s) {
    state = s;
    notifyListeners();
  }
}
