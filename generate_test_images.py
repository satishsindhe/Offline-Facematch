"""
Generate test face images offline (no internet needed)

This creates simple synthetic face images for testing the API
without needing real photos or internet connection.
"""

from PIL import Image, ImageDraw
import random


def create_face_image(filename, seed=None):
    """Create a synthetic face-like image for testing."""
    if seed:
        random.seed(seed)
    
    # Create white canvas
    img = Image.new('RGB', (400, 400), color='white')
    draw = ImageDraw.Draw(img)
    
    # Face (ellipse)
    face_color = (255, 220, 177)  # skin tone
    draw.ellipse([100, 80, 300, 320], fill=face_color, outline='black', width=2)
    
    # Eyes
    eye_y = 160
    # Left eye
    draw.ellipse([140, eye_y, 170, eye_y + 30], fill='white', outline='black', width=2)
    draw.ellipse([150, eye_y + 10, 160, eye_y + 20], fill='black')
    # Right eye
    draw.ellipse([230, eye_y, 260, eye_y + 30], fill='white', outline='black', width=2)
    draw.ellipse([240, eye_y + 10, 250, eye_y + 20], fill='black')
    
    # Nose
    nose_y = 220
    draw.line([(200, 190), (200, nose_y)], fill='black', width=2)
    draw.arc([190, nose_y - 10, 210, nose_y + 10], 0, 180, fill='black', width=2)
    
    # Mouth
    mouth_y = 260
    mouth_width = 40 + random.randint(-10, 10)
    draw.arc([200 - mouth_width, mouth_y - 20, 200 + mouth_width, mouth_y + 20],
             0, 180, fill='black', width=3)
    
    # Hair (randomized for variety)
    hair_style = random.randint(1, 3)
    if hair_style == 1:
        draw.ellipse([80, 50, 320, 150], fill='black')
    elif hair_style == 2:
        draw.rectangle([90, 60, 310, 100], fill=(139, 69, 19))  # brown
    else:
        draw.ellipse([90, 60, 310, 140], fill=(105, 105, 105))  # dark gray
    
    # Redraw face outline
    draw.ellipse([100, 80, 300, 320], outline='black', width=2)
    
    # Save
    img.save(filename, 'JPEG', quality=95)
    print(f"✅ Created: {filename}")


if __name__ == "__main__":
    import os
    
    # Create test_images folder
    os.makedirs('test_images', exist_ok=True)
    
    print("\n" + "="*60)
    print("🎨 Generating Test Face Images (Offline)")
    print("="*60)
    
    # Create different faces
    create_face_image('test_images/face1.jpg', seed=42)
    create_face_image('test_images/face2.jpg', seed=123)
    create_face_image('test_images/face3.jpg', seed=456)
    create_face_image('test_images/face4.jpg', seed=789)
    
    print("\n" + "="*60)
    print("✅ Test images created in: test_images/")
    print("="*60)
    print("\n💡 Now run: python simple_test.py")
    print("   Or open: http://127.0.0.1:8000/docs")
