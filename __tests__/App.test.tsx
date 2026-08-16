/**
 * @format
 */

import React from 'react';
import ReactTestRenderer from 'react-test-renderer';

jest.mock('../src/faceMatch', () => ({
  FaceCamera: 'FaceCameraView',
  FaceMatch: {
    isModelReady: jest.fn().mockResolvedValue(true),
    pickImage: jest.fn().mockResolvedValue(null),
    generateEmbedding: jest.fn(),
    generateReferenceEmbedding: jest.fn(),
    compareFaces: jest.fn(),
    compareEmbeddings: jest.fn(),
  },
}));

import App from '../App';

test('renders correctly', async () => {
  await ReactTestRenderer.act(async () => {
    ReactTestRenderer.create(<App />);
    await Promise.resolve();
  });
}, 30000);
