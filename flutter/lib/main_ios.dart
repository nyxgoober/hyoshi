import 'package:path_provider/path_provider.dart';

import 'bridge/output_sink.dart';
import 'ios/ios_bridge_client.dart';
import 'main.dart';

/// iOS entry point: `flutter build ios -t lib/main_ios.dart`.
Future<void> main() => runHyoshi(
  mobileBackend: () async {
    final documents = await getApplicationDocumentsDirectory();
    return (
      IosBridgeClient(),
      DirectoryOutputSink(environment: {'HOME': documents.path}),
    );
  },
);
