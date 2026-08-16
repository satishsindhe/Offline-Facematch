import React, {useEffect, useRef, useState} from 'react';
import {
  Image,
  PermissionsAndroid,
  Platform,
  Pressable,
  SafeAreaView,
  ScrollView,
  StatusBar,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import {
  FaceCamera,
  FaceMatch,
  type FaceCameraHandle,
  type MatchResult,
} from './src/faceMatch';

function App(): React.JSX.Element {
  const cameraRef = useRef<FaceCameraHandle>(null);
  const activeCameraSessionRef = useRef(0);
  const [modelReady, setModelReady] = useState<boolean | null>(null);
  const [cameraVisible, setCameraVisible] = useState(false);
  const [pendingCameraStart, setPendingCameraStart] = useState(false);
  const [cameraStarted, setCameraStarted] = useState(false);
  const [cameraSessionId, setCameraSessionId] = useState(0);
  const [referenceUri, setReferenceUri] = useState<string>();
  const [referenceEmbedding, setReferenceEmbedding] = useState<number[]>();
  const [selfieUri, setSelfieUri] = useState<string>();
  const [selfieEmbedding, setSelfieEmbedding] = useState<number[]>();
  const [result, setResult] = useState<MatchResult>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const cameraStarting = cameraVisible && !cameraStarted;

  useEffect(() => {
    FaceMatch.isModelReady()
      .then(setModelReady)
      .catch(reason => {
        setModelReady(false);
        setError(errorMessage(reason));
      });
  }, []);

  useEffect(() => {
    if (!cameraVisible || !pendingCameraStart || !cameraRef.current) {
      return;
    }

    cameraRef.current.startLiveness();
    cameraRef.current.startCamera();
    setPendingCameraStart(false);
  }, [cameraVisible, pendingCameraStart]);

  const chooseImage = async (target: 'reference' | 'selfie') => {
    setError(undefined);
    const uri = await FaceMatch.pickImage();
    if (!uri) {
      return;
    }
    if (target === 'reference') {
      setBusy(true);
      try {
        const extraction = await FaceMatch.generateReferenceEmbedding(uri);
        if (extraction.faceCount !== 1) {
          throw new Error('Choose a reference photo containing one clear face.');
        }
        setReferenceUri(uri);
        setReferenceEmbedding(extraction.embedding);
      } catch (reason) {
        setError(errorMessage(reason));
        return;
      } finally {
        setBusy(false);
      }
    } else {
      if (selfieUri) {
        await FaceMatch.discardCapture(selfieUri).catch(() => false);
      }
      stopCamera();
      setSelfieUri(uri);
      setSelfieEmbedding(undefined);
    }
    setResult(undefined);
  };

  const startCamera = async () => {
    setError(undefined);
    if (Platform.OS !== 'android') {
      setError('This migration currently provides the Android implementation.');
      return;
    }
    const permission = await PermissionsAndroid.request(
      PermissionsAndroid.PERMISSIONS.CAMERA,
      {
        title: 'Camera permission',
        message: 'Camera access is required for live face capture and liveness.',
        buttonPositive: 'Continue',
        buttonNegative: 'Cancel',
      },
    );
    if (permission !== PermissionsAndroid.RESULTS.GRANTED) {
      setError('Camera permission was denied.');
      return;
    }
    if (selfieUri) {
      await FaceMatch.discardCapture(selfieUri).catch(() => false);
    }
    setSelfieUri(undefined);
    setSelfieEmbedding(undefined);
    setResult(undefined);
    // A terminal anti-spoof error disposes the previous native camera view.
    // Always mount a fresh view so a stopped CameraX executor/session cannot
    // be reused by the next attempt.
    const nextSessionId = activeCameraSessionRef.current + 1;
    activeCameraSessionRef.current = nextSessionId;
    setCameraSessionId(nextSessionId);
    setCameraStarted(false);
    setCameraVisible(true);
    setPendingCameraStart(true);
  };

  const stopCamera = () => {
    setPendingCameraStart(false);
    cameraRef.current?.stopCamera();
    setCameraVisible(false);
    setCameraStarted(false);
  };

  const compare = async () => {
    if (!referenceUri || !selfieUri) {
      return;
    }
    setBusy(true);
    setError(undefined);
    setResult(undefined);
    try {
      const matchResult =
        referenceEmbedding && selfieEmbedding
          ? await FaceMatch.compareEmbeddings(
              referenceEmbedding,
              selfieEmbedding,
            )
          : await FaceMatch.compareFaces(referenceUri, selfieUri);
      setResult(matchResult);
      await FaceMatch.discardCapture(selfieUri).catch(() => false);
      setSelfieUri(undefined);
      setSelfieEmbedding(undefined);
    } catch (reason) {
      setError(errorMessage(reason));
    } finally {
      setBusy(false);
    }
  };

  const compareCapturedSelfie = async (
    capturedUri: string,
    capturedEmbedding: number[],
  ) => {
    if (!referenceUri) {
      // Keep the capture so the existing manual verification flow still works
      // when a reference image has not been selected yet.
      setSelfieUri(capturedUri);
      return;
    }
    setBusy(true);
    setError(undefined);
    setResult(undefined);
    try {
      const currentReferenceEmbedding =
        referenceEmbedding ??
        (await FaceMatch.generateReferenceEmbedding(referenceUri)).embedding;
      if (!referenceEmbedding) {
        setReferenceEmbedding(currentReferenceEmbedding);
      }
      const matchResult = await FaceMatch.compareEmbeddings(
        currentReferenceEmbedding,
        capturedEmbedding,
      );
      setResult(matchResult);
      await FaceMatch.discardCapture(capturedUri).catch(() => false);
      setSelfieUri(undefined);
      setSelfieEmbedding(undefined);
    } catch (reason) {
      // Retain the captured image so the user can retry verification.
      setSelfieUri(capturedUri);
      setSelfieEmbedding(capturedEmbedding);
      setError(errorMessage(reason));
    } finally {
      setBusy(false);
    }
  };

  return (
    <SafeAreaView style={styles.safeArea}>
      <StatusBar barStyle="light-content" backgroundColor="#123524" />
      <ScrollView contentContainerStyle={styles.content}>
        <View style={styles.header}>
          <Text style={styles.eyebrow}>100% ON-DEVICE • NO NETWORK REQUIRED</Text>
          <Text style={styles.title}>Offline Face Match</Text>
          <Text style={styles.subtitle}>
            CameraX · ML Kit · ONNX Runtime · Active liveness
          </Text>
          <Text style={styles.modelStatus}>
            {modelReady === null
              ? 'Loading face model…'
              : modelReady
                ? '● Model ready'
                : '● Model unavailable'}
          </Text>
        </View>

        <View style={styles.card}>
          <Text style={styles.cardTitle}>1. Reference photo</Text>
          {referenceUri ? (
            <Image source={{uri: referenceUri}} style={styles.imagePreview} />
          ) : (
            <View style={styles.placeholder}>
              <Text style={styles.placeholderText}>Choose an ID or reference portrait</Text>
            </View>
          )}
          <Pressable style={styles.secondaryButton} onPress={() => chooseImage('reference')}>
            <Text style={styles.secondaryButtonText}>Choose reference image</Text>
          </Pressable>
        </View>

        <View style={styles.card}>
          <Text style={styles.cardTitle}>2. Live selfie and liveness</Text>
          {cameraVisible ? (
            <View
              style={[
                styles.cameraFrame,
                !cameraStarted && styles.cameraFrameHidden,
              ]}>
              <FaceCamera
                key={cameraSessionId}
                ref={cameraRef}
                style={styles.camera}
                requireLiveness
                autoCaptureOnLiveness
                onCapture={async event => {
                  if (cameraSessionId !== activeCameraSessionRef.current) {
                    return;
                  }
                  const capturedUri = event.nativeEvent.uri;
                  const capturedEmbedding = event.nativeEvent.embedding;
                  setSelfieUri(capturedUri);
                  setSelfieEmbedding(capturedEmbedding);
                  setResult(undefined);
                  setCameraVisible(false);
                  setPendingCameraStart(false);
                  setCameraStarted(false);
                  await compareCapturedSelfie(
                    capturedUri,
                    capturedEmbedding,
                  );
                }}
                onCameraState={event => {
                  if (cameraSessionId !== activeCameraSessionRef.current) {
                    return;
                  }
                  const started = event.nativeEvent.state === 'started';
                  setCameraStarted(started);
                  if (!started) {
                    setPendingCameraStart(false);
                  }
                }}
                onError={event => {
                  if (cameraSessionId !== activeCameraSessionRef.current) {
                    return;
                  }
                  // Stop before unmounting. In particular, spoof detection can
                  // race the native "stopped" event, so reset JS state here
                  // instead of relying on that event to survive unmounting.
                  cameraRef.current?.stopCamera();
                  setPendingCameraStart(false);
                  setCameraVisible(false);
                  setCameraStarted(false);
                  setError(event.nativeEvent.message);
                }}
              />
            </View>
          ) : null}
          {result ? (
            <Pressable style={styles.startAgainButton} onPress={startCamera}>
              <Text style={styles.primaryButtonText}>Start camera again</Text>
            </Pressable>
          ) : (
            <View style={styles.buttonRow}>
              <Pressable
                style={[
                  styles.primaryButton,
                  cameraStarting && styles.disabledButton,
                ]}
                disabled={cameraStarting}
                onPress={startCamera}>
                <Text style={styles.primaryButtonText}>
                  {cameraStarting
                    ? 'Starting camera…'
                    : cameraStarted
                      ? 'Restart liveness'
                      : 'Start camera'}
                </Text>
              </Pressable>
              {cameraStarted ? (
                <Pressable style={styles.stopButton} onPress={stopCamera}>
                  <Text style={styles.primaryButtonText}>Stop camera</Text>
                </Pressable>
              ) : null}
            </View>
          )}
          <Pressable style={styles.linkButton} onPress={() => chooseImage('selfie')}>
            <Text style={styles.linkText}>Or use an existing selfie</Text>
          </Pressable>
          {selfieUri ? <Image source={{uri: selfieUri}} style={styles.selfiePreview} /> : null}
        </View>

        <Pressable
          style={[
            styles.verifyButton,
            (!referenceUri || !selfieUri || busy || modelReady !== true) && styles.disabledButton,
          ]}
          disabled={!referenceUri || !selfieUri || busy || modelReady !== true}
          onPress={compare}>
          <Text style={styles.verifyText}>{busy ? 'Comparing on device…' : 'Verify identity'}</Text>
        </Pressable>

        {error ? <Text style={styles.error}>{error}</Text> : null}
        {result ? (
          <View style={styles.resultCard}>
            <Text style={[styles.resultLabel, result.isMatch && styles.matchText]}>
              {result.label}
            </Text>
            <Text style={styles.score}>{result.similarityScore.toFixed(2)}%</Text>
            <Text style={styles.resultHint}>Match ≥ 80% · Possible ≥ 65%</Text>
          </View>
        ) : null}
      </ScrollView>
    </SafeAreaView>
  );
}

function errorMessage(reason: unknown): string {
  return reason instanceof Error ? reason.message : String(reason);
}

const styles = StyleSheet.create({
  safeArea: {flex: 1, backgroundColor: '#EEF3EF'},
  content: {paddingBottom: 36},
  header: {backgroundColor: '#123524', paddingHorizontal: 22, paddingVertical: 26},
  eyebrow: {color: '#F5B942', fontSize: 11, fontWeight: '700', letterSpacing: 0.8},
  title: {color: '#FFFFFF', fontSize: 30, fontWeight: '800', marginTop: 7},
  subtitle: {color: '#D4E7D9', fontSize: 13, marginTop: 5},
  modelStatus: {color: '#80E6A0', fontSize: 12, fontWeight: '600', marginTop: 14},
  card: {backgroundColor: '#FFFFFF', borderRadius: 14, marginHorizontal: 16, marginTop: 16, padding: 16},
  cardTitle: {color: '#193527', fontSize: 17, fontWeight: '800', marginBottom: 12},
  placeholder: {height: 150, backgroundColor: '#F2F5F2', borderRadius: 10, alignItems: 'center', justifyContent: 'center'},
  placeholderText: {color: '#718078', fontSize: 14},
  imagePreview: {height: 190, width: '100%', resizeMode: 'contain', backgroundColor: '#F2F5F2', borderRadius: 10},
  selfiePreview: {height: 150, width: '100%', resizeMode: 'contain', backgroundColor: '#F2F5F2', borderRadius: 10, marginTop: 12},
  cameraFrame: {height: 390, overflow: 'hidden', borderRadius: 12, backgroundColor: '#111111'},
  cameraFrameHidden: {height: 0, borderRadius: 0},
  camera: {flex: 1},
  buttonRow: {flexDirection: 'row', gap: 10, marginTop: 14},
  primaryButton: {flex: 1, backgroundColor: '#1E5A38', borderRadius: 9, paddingVertical: 13, alignItems: 'center'},
  stopButton: {flex: 1, backgroundColor: '#B42318', borderRadius: 9, paddingVertical: 13, alignItems: 'center'},
  startAgainButton: {backgroundColor: '#1E5A38', borderRadius: 9, paddingVertical: 13, alignItems: 'center', marginTop: 2},
  primaryButtonText: {color: '#FFFFFF', fontSize: 14, fontWeight: '800'},
  secondaryButton: {borderColor: '#1E5A38', borderWidth: 1.5, borderRadius: 9, paddingVertical: 12, alignItems: 'center', marginTop: 12},
  secondaryButtonText: {color: '#1E5A38', fontSize: 14, fontWeight: '700'},
  linkButton: {paddingVertical: 12, alignItems: 'center'},
  linkText: {color: '#23629A', fontSize: 13, fontWeight: '600'},
  verifyButton: {backgroundColor: '#E1991D', borderRadius: 11, marginHorizontal: 16, marginTop: 16, paddingVertical: 17, alignItems: 'center'},
  verifyText: {color: '#FFFFFF', fontSize: 17, fontWeight: '800'},
  disabledButton: {opacity: 0.42},
  error: {backgroundColor: '#FBE4E4', color: '#8C2626', borderRadius: 9, marginHorizontal: 16, marginTop: 12, padding: 13},
  resultCard: {backgroundColor: '#FFFFFF', borderColor: '#D6A13A', borderWidth: 1, borderRadius: 14, marginHorizontal: 16, marginTop: 16, padding: 20, alignItems: 'center'},
  resultLabel: {color: '#A52A2A', fontSize: 20, fontWeight: '800'},
  matchText: {color: '#217A42'},
  score: {color: '#193527', fontSize: 44, fontWeight: '900', marginTop: 8},
  resultHint: {color: '#718078', fontSize: 12, marginTop: 2},
});

export default App;
